/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

import android.content.SharedPreferences
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class VeilViewTileService : TileService() {
    private val listener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == VeilView.KEY_ENABLED) updateTile()
        }

    override fun onStartListening() {
        VeilView.prefs(this).registerOnSharedPreferenceChangeListener(listener)
        updateTile()
    }

    override fun onStopListening() {
        VeilView.prefs(this).unregisterOnSharedPreferenceChangeListener(listener)
    }

    override fun onClick() {
        VeilView.setEnabled(this, !VeilView.isEnabled(this))
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        tile.state = if (VeilView.isEnabled(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
