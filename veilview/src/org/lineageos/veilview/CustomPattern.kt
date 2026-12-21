/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns a user image into a VeilView source pattern: the size of the stock ones, with every channel
 * either 0 or 255 like theirs.
 */
object CustomPattern {
    private const val FILE_NAME = "custom_pattern.png"

    // Share of the darkest and brightest values left out of the contrast stretch
    private const val CLIP = 0.02

    fun file(context: Context) =
        File(context.createDeviceProtectedStorageContext().filesDir, FILE_NAME)

    fun exists(context: Context) = file(context).isFile

    /** Converts and stores the image. Slow, keep it off the main thread. */
    fun import(context: Context, uri: Uri): Boolean {
        val size =
            BitmapFactory.Options()
                .apply { inJustDecodeBounds = true }
                .also { VeilView.decodePattern(context, 0, it) }
        val width = size.outWidth
        val height = size.outHeight
        if (width <= 0 || height <= 0) {
            Log.e(TAG, "Unable to read the stock pattern size")
            return false
        }

        val source =
            try {
                decode(context, uri, width, height)
            } catch (e: IOException) {
                Log.e(TAG, "Unable to decode $uri", e)
                return false
            }
        val pattern = toPattern(centerCrop(source, width, height))

        val target = file(context)
        val temp = File(target.parentFile, "$FILE_NAME.tmp")
        try {
            temp.outputStream().use { pattern.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } catch (e: IOException) {
            Log.e(TAG, "Unable to write $temp", e)
            temp.delete()
            return false
        }
        return temp.renameTo(target)
    }

    private fun decode(context: Context, uri: Uri, width: Int, height: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) {
            decoder,
            info,
            _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // No need to decode much more than what the crop keeps
            val scale =
                max(width * 2f / info.size.width, height * 2f / info.size.height).coerceAtMost(1f)
            decoder.setTargetSize(
                max(1, (info.size.width * scale).roundToInt()),
                max(1, (info.size.height * scale).roundToInt()),
            )
        }

    private fun centerCrop(source: Bitmap, width: Int, height: Int): Bitmap {
        val scale = max(width.toFloat() / source.width, height.toFloat() / source.height)
        val matrix =
            Matrix().apply {
                setScale(scale, scale)
                postTranslate(
                    (width - source.width * scale) / 2f,
                    (height - source.height * scale) / 2f,
                )
            }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.WHITE)
            Canvas(this).drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }

    /** Stretches the contrast of each channel, then dithers it down to one bit. */
    private fun toPattern(image: Bitmap): Bitmap {
        val width = image.width
        val height = image.height
        val pixels = IntArray(width * height)
        image.getPixels(pixels, 0, width, 0, 0, width, height)

        val out = IntArray(pixels.size) { 0xff shl 24 }
        for (shift in intArrayOf(16, 8, 0)) {
            val channel = FloatArray(pixels.size) { (pixels[it] shr shift and 0xff).toFloat() }
            stretch(channel)
            dither(channel, width, height)
            for (i in out.indices) {
                if (channel[i] >= 128f) out[i] = out[i] or (0xff shl shift)
            }
        }
        return Bitmap.createBitmap(out, width, height, Bitmap.Config.ARGB_8888)
    }

    private fun stretch(channel: FloatArray) {
        val histogram = IntArray(256)
        for (v in channel) histogram[v.toInt()]++
        val clip = (channel.size * CLIP).toInt()
        var low = 0
        var count = 0
        while (low < 255 && count + histogram[low] <= clip) count += histogram[low++]
        var high = 255
        count = 0
        while (high > 0 && count + histogram[high] <= clip) count += histogram[high--]
        if (high <= low) return
        val factor = 255f / (high - low)
        for (i in channel.indices) channel[i] = ((channel[i] - low) * factor).coerceIn(0f, 255f)
    }

    /** Floyd-Steinberg; leaves every value at either 0 or 255. */
    private fun dither(channel: FloatArray, width: Int, height: Int) {
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                val old = channel[i]
                val new = if (old >= 128f) 255f else 0f
                channel[i] = new
                val error = old - new
                if (x + 1 < width) channel[i + 1] += error * 7 / 16
                if (y + 1 < height) {
                    if (x > 0) channel[i + width - 1] += error * 3 / 16
                    channel[i + width] += error * 5 / 16
                    if (x + 1 < width) channel[i + width + 1] += error * 1 / 16
                }
            }
        }
    }
}
