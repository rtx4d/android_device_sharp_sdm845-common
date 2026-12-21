/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

import android.app.Application
import android.os.SystemProperties

class VeilViewApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The process is persistent; bring the pattern back when it gets restarted. During boot the
        // display HAL still resets the display mode, BootCompletedReceiver takes care of that.
        if (SystemProperties.getBoolean("sys.boot_completed", false) && VeilView.isEnabled(this)) {
            VeilView.update(this)
        }
    }
}
