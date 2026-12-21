/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.UserHandle

const val TAG = "VeilView"

/** VeilView settings, kept in device protected storage so they are readable before unlock. */
object VeilView {
    const val KEY_ENABLED = "veilview_enabled"
    const val KEY_PATTERN = "veilview_pattern"
    const val KEY_DENSITY = "veilview_density"
    // Bumped whenever a new custom image is stored, so the pattern gets reloaded
    const val KEY_CUSTOM_VERSION = "veilview_custom_version"

    const val STOCK_PATTERNS = 4
    const val CUSTOM_PATTERN = STOCK_PATTERNS
    const val PATTERNS = STOCK_PATTERNS + 1
    const val DEFAULT_PATTERN = 0
    const val DENSITIES = 3
    const val DEFAULT_DENSITY = 1

    const val PREFS_NAME = "veilview"

    private val STOCK_PATTERN_RES =
        intArrayOf(R.raw.pattern1, R.raw.pattern2, R.raw.pattern3, R.raw.pattern4)

    fun prefs(context: Context): SharedPreferences =
        context
            .createDeviceProtectedStorageContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context) = prefs(context).getBoolean(KEY_ENABLED, false)

    // Stored as strings, the way ListPreference writes them
    fun pattern(context: Context) = index(context, KEY_PATTERN, DEFAULT_PATTERN, PATTERNS)

    fun density(context: Context) = index(context, KEY_DENSITY, DEFAULT_DENSITY, DENSITIES)

    fun customVersion(context: Context) = prefs(context).getLong(KEY_CUSTOM_VERSION, 0)

    private fun useCustom(context: Context, index: Int) =
        index == CUSTOM_PATTERN && CustomPattern.exists(context)

    /** The custom pattern falls back to the first stock one until an image is chosen. */
    fun patternKey(context: Context, index: Int) =
        if (useCustom(context, index)) "custom" else "stock${stockIndex(index)}"

    fun decodePattern(context: Context, index: Int, options: BitmapFactory.Options): Bitmap? =
        if (useCustom(context, index)) {
            BitmapFactory.decodeFile(CustomPattern.file(context).path, options)
        } else {
            context.resources.openRawResource(STOCK_PATTERN_RES[stockIndex(index)]).use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }

    private fun stockIndex(index: Int) = if (index < STOCK_PATTERNS) index else 0

    private fun index(context: Context, key: String, default: Int, count: Int) =
        (prefs(context).getString(key, null)?.toIntOrNull() ?: default).coerceIn(0, count - 1)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).commit()
        update(context)
    }

    /** Applies the current settings; the service stops itself when VeilView is off. */
    fun update(context: Context) {
        context.startServiceAsUser(Intent(context, VeilViewService::class.java), UserHandle.SYSTEM)
    }
}
