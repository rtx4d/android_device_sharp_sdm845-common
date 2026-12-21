/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BLASTBufferQueue
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.Surface
import android.view.SurfaceControl
import java.nio.IntBuffer
import java.util.concurrent.Executors
import lineageos.hardware.DisplayMode
import lineageos.hardware.LineageHardwareManager

/**
 * Shows the VeilView pattern and switches the panel to the matching VeilView display mode.
 *
 * The pattern is a top level SurfaceFlinger layer rather than a window, so window manager
 * animations never change its alpha or position: the IGC table of the VeilView modes only decodes
 * the exact pattern levels. It stays in the panel's natural orientation, so every row of it lands
 * on the same physical panel row.
 *
 * Either of the pattern and the display mode alone garbles the picture, so they are only switched
 * behind an opaque black cover, which looks nearly the same in all modes. It can only be faded in
 * the normal mode, as blending changes the pattern levels.
 */
class VeilViewService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var displayManager: DisplayManager
    private var layer: PatternLayer? = null
    private var cover: Cover? = null
    private var shownSource: String? = null
    private var veilMode: Int? = null
    private var retryAttempt = 0
    private var state = State.OFF

    // Bumped on every transition, so stale callbacks can tell they are stale
    private var transition = 0

    private enum class State {
        OFF,
        ENABLING,
        ON,
        DISABLING,
    }

    private val prefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> apply() }

    private val displayListener =
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit

            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY) layer?.setRotation(rotation())
            }
        }

    private val retry = Runnable { apply() }

    override fun onCreate() {
        super.onCreate()
        displayManager = getSystemService(DisplayManager::class.java)
        VeilView.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
        displayManager.registerDisplayListener(displayListener, handler)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        apply()
        return START_STICKY
    }

    override fun onDestroy() {
        VeilView.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        displayManager.unregisterDisplayListener(displayListener)
        handler.removeCallbacks(retry)
        transition++
        restoreDisplayMode()
        releaseLayers()
        executor.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun apply() {
        handler.removeCallbacks(retry)
        if (!VeilView.isEnabled(this)) {
            shownSource = null
            retryAttempt = 0
            when (state) {
                State.OFF -> stopSelf()
                State.DISABLING -> Unit
                else -> disable()
            }
            return
        }
        val pattern = VeilView.pattern(this)
        val version = if (pattern == VeilView.CUSTOM_PATTERN) VeilView.customVersion(this) else 0
        val key = "${VeilView.patternKey(this, pattern)}:$version"
        if (key == shownSource) {
            // Otherwise still loading, the mode gets switched at the end
            if (state == State.ON) setDisplayMode(VeilView.density(this))
            return
        }
        shownSource = key
        executor.execute {
            val bitmap = loadPattern(pattern) ?: return@execute
            // apply() runs again for unrelated changes, only drop outdated patterns
            handler.post { if (key == shownSource) show(bitmap) }
        }
    }

    private fun show(bitmap: Bitmap) {
        val current = layer ?: PatternLayer(bitmap.width, bitmap.height).also { layer = it }
        current.setRotation(rotation())
        current.draw(bitmap)
        if (state == State.OFF || state == State.DISABLING) enable(current)
    }

    private fun enable(pattern: PatternLayer) {
        val id = ++transition
        state = State.ENABLING
        val cover = cover ?: Cover().also { cover = it }
        fadeCover(cover, id, 1f) {
            onCommitted(
                id,
                {
                    cover.setAlpha(it, 1f)
                    pattern.show(it)
                },
            ) {
                if (!setDisplayMode(VeilView.density(this))) {
                    onEnableFailed()
                    return@onCommitted
                }
                retryAttempt = 0
                afterFrames(MODE_SWITCH_FRAMES) {
                    if (id != transition) return@afterFrames
                    state = State.ON
                    releaseCover()
                    // The density might have been changed in the meantime
                    setDisplayMode(VeilView.density(this))
                }
            }
        }
    }

    /** The HAL fails while the display stack is still coming up during boot. */
    private fun onEnableFailed() {
        transition++
        state = State.OFF
        shownSource = null
        releaseLayers()
        if (retryAttempt++ < DISPLAY_MODE_RETRIES) {
            handler.postDelayed(retry, DISPLAY_MODE_RETRY_DELAY_MS)
        } else {
            Log.e(TAG, "Unable to set the display mode")
        }
    }

    private fun disable() {
        val id = ++transition
        state = State.DISABLING
        val cover = cover ?: Cover().also { cover = it }
        // Nothing to hide until the pattern is on screen
        val alpha = if (veilMode == null) cover.alpha else 1f
        onCommitted(id, { cover.setAlpha(it, alpha) }) {
            restoreDisplayMode()
            afterFrames(MODE_SWITCH_FRAMES) {
                if (id != transition) return@afterFrames
                layer?.release()
                layer = null
                fadeCover(cover, id, 0f) {
                    state = State.OFF
                    releaseCover()
                    stopSelf()
                }
            }
        }
    }

    private fun releaseCover() {
        cover?.release()
        cover = null
    }

    private fun releaseLayers() {
        layer?.release()
        layer = null
        releaseCover()
    }

    /** Runs the action once the transaction has reached the panel. */
    private fun onCommitted(
        id: Int,
        block: (SurfaceControl.Transaction) -> Unit,
        action: () -> Unit,
    ) {
        SurfaceControl.Transaction()
            .also(block)
            .addTransactionCommittedListener(Runnable::run) {
                // Committed only means latched
                handler.post { afterFrames(2) { if (id == transition) action() } }
            }
            .apply()
    }

    private fun fadeCover(cover: Cover, id: Int, target: Float, onEnd: () -> Unit) {
        val from = cover.alpha
        val start = SystemClock.uptimeMillis()
        fun step() {
            if (id != transition) return
            val progress = (SystemClock.uptimeMillis() - start).toFloat() / FADE_DURATION_MS
            if (from == target || progress >= 1f) {
                onEnd()
                return
            }
            SurfaceControl.Transaction()
                .also { cover.setAlpha(it, from + (target - from) * progress) }
                .apply()
            afterFrames(1, ::step)
        }
        step()
    }

    private fun afterFrames(count: Int, action: () -> Unit) {
        Choreographer.getInstance().postFrameCallback {
            if (count <= 1) action() else afterFrames(count - 1, action)
        }
    }

    private fun rotation() =
        displayManager.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0

    private fun loadPattern(pattern: Int): Bitmap? {
        val options =
            BitmapFactory.Options().apply {
                inScaled = false
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val src = VeilView.decodePattern(this, pattern, options)
        if (src == null) {
            Log.e(TAG, "Unable to decode pattern $pattern")
            return null
        }
        val pixels = IntArray(src.width * src.height)
        src.getPixels(pixels, 0, src.width, 0, 0, src.width, src.height)
        val out = PatternGenerator.generate(src.width, src.height, pixels)
        // Copy the raw bytes; createBitmap(int[]) would premultiply the levels by alpha
        return Bitmap.createBitmap(src.width * 4, src.height * 4, Bitmap.Config.ARGB_8888).apply {
            copyPixelsFromBuffer(IntBuffer.wrap(out))
        }
    }

    private fun setDisplayMode(density: Int): Boolean {
        val id = resources.getIntArray(R.array.config_densityDisplayModes)[density]
        if (veilMode == id) return true
        val ok =
            try {
                LineageHardwareManager.getInstance(this).setDisplayMode(DisplayMode(id, ""), false)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Setting display mode $id failed", e)
                false
            }
        if (ok) veilMode = id
        return ok
    }

    private fun restoreDisplayMode() {
        if (veilMode == null) return
        veilMode = null
        try {
            val hw = LineageHardwareManager.getInstance(this)
            hw.defaultDisplayMode?.let { hw.setDisplayMode(it, false) }
        } catch (e: RuntimeException) {
            Log.e(TAG, "Unable to restore the default display mode", e)
        }
    }

    /** A top level layer above everything on the default display, sized like the panel. */
    private class PatternLayer(private val width: Int, private val height: Int) {
        private val surfaceControl =
            SurfaceControl.Builder()
                .setName("VeilView")
                .setBLASTLayer()
                .setBufferSize(width, height)
                .setFormat(PixelFormat.RGBA_8888)
                .setHidden(true)
                .build()
        private val bufferQueue =
            BLASTBufferQueue("VeilView", surfaceControl, width, height, PixelFormat.RGBA_8888)
        private val surface = bufferQueue.createSurface()
        private val paint =
            Paint().apply {
                blendMode = BlendMode.SRC
                isFilterBitmap = false
            }
        private val matrix = Matrix()
        private var bitmap: Bitmap? = null
        private var rotation = Surface.ROTATION_0

        fun draw(bitmap: Bitmap) {
            this.bitmap = bitmap
            render()
        }

        fun setRotation(rotation: Int) {
            if (rotation == this.rotation) return
            this.rotation = rotation
            render()
        }

        /**
         * SurfaceFlinger rotates every layer with the display, so the buffer is drawn in the
         * display's logical orientation with the rotation undone in software. Turning the layer
         * itself instead gets it cropped to the unrotated display bounds.
         */
        private fun render() {
            val bitmap = bitmap ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            val landscape = rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
            matrix.reset()
            when (rotation) {
                Surface.ROTATION_270 -> {
                    matrix.setRotate(-90f)
                    matrix.postTranslate(0f, w)
                }
                Surface.ROTATION_180 -> {
                    matrix.setRotate(180f)
                    matrix.postTranslate(w, h)
                }
                Surface.ROTATION_90 -> {
                    matrix.setRotate(90f)
                    matrix.postTranslate(h, 0f)
                }
            }
            val bufferWidth = if (landscape) height else width
            val bufferHeight = if (landscape) width else height
            bufferQueue.update(surfaceControl, bufferWidth, bufferHeight, PixelFormat.RGBA_8888)
            // Software canvas: the bytes reach the buffer exactly as they are
            val canvas = surface.lockCanvas(null)
            try {
                canvas.drawBitmap(bitmap, matrix, paint)
            } finally {
                surface.unlockCanvasAndPost(canvas)
            }
        }

        fun show(transaction: SurfaceControl.Transaction) {
            transaction
                .setLayerStack(surfaceControl, DEFAULT_LAYER_STACK)
                .setLayer(surfaceControl, PATTERN_LAYER)
                // Only meaningful on the panel itself
                .setSkipScreenshot(surfaceControl, true)
                .setTrustedOverlay(surfaceControl, true)
                .show(surfaceControl)
        }

        fun release() {
            SurfaceControl.Transaction().remove(surfaceControl).apply()
            surface.release()
            bufferQueue.destroy()
        }
    }

    /** A black layer above the pattern. */
    private class Cover {
        private val surfaceControl =
            SurfaceControl.Builder()
                .setName("VeilViewCover")
                .setColorLayer()
                .setHidden(true)
                .build()
        var alpha = 0f
            private set

        fun setAlpha(transaction: SurfaceControl.Transaction, alpha: Float) {
            this.alpha = alpha
            transaction
                .setLayerStack(surfaceControl, DEFAULT_LAYER_STACK)
                .setLayer(surfaceControl, COVER_LAYER)
                .setColor(surfaceControl, floatArrayOf(0f, 0f, 0f))
                .setAlpha(surfaceControl, alpha)
                .setSkipScreenshot(surfaceControl, true)
                .setTrustedOverlay(surfaceControl, true)
                .show(surfaceControl)
        }

        fun release() {
            SurfaceControl.Transaction().remove(surfaceControl).apply()
        }
    }

    companion object {
        private const val COVER_LAYER = Int.MAX_VALUE
        private const val PATTERN_LAYER = COVER_LAYER - 1
        private const val FADE_DURATION_MS = 150L
        // The mode is only applied with one of the next frames
        private const val MODE_SWITCH_FRAMES = 8
        private const val DISPLAY_MODE_RETRIES = 20
        private const val DISPLAY_MODE_RETRY_DELAY_MS = 500L
        private const val DEFAULT_LAYER_STACK = 0
    }
}
