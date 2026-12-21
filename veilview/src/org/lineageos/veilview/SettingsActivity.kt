/*
 * SPDX-FileCopyrightText: 2026 The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.veilview

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragment
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.collapsingtoolbar.R as CollapsingToolbarR
import java.util.concurrent.Executors

class SettingsActivity : CollapsingToolbarBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fragmentManager
            .beginTransaction()
            .replace(CollapsingToolbarR.id.content_frame, SettingsFragment(), TAG)
            .commit()
    }
}

class SettingsFragment : PreferenceFragment(), SharedPreferences.OnSharedPreferenceChangeListener {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var patternPreference: ListPreference
    private lateinit var customImagePreference: Preference

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceManager.setStorageDeviceProtected()
        preferenceManager.sharedPreferencesName = VeilView.PREFS_NAME
        addPreferencesFromResource(R.xml.settings)

        patternPreference = findPreference(VeilView.KEY_PATTERN)!!
        patternPreference.setOnPreferenceChangeListener { _, value ->
            val custom = value == VeilView.CUSTOM_PATTERN.toString()
            if (custom && !CustomPattern.exists(context)) {
                // Only switch to it once there is an image
                pickImage()
                false
            } else {
                customImagePreference.isVisible = custom
                true
            }
        }

        customImagePreference = findPreference(KEY_CUSTOM_IMAGE)!!
        customImagePreference.isVisible = VeilView.pattern(context) == VeilView.CUSTOM_PATTERN
        customImagePreference.setOnPreferenceClickListener {
            pickImage()
            true
        }
    }

    override fun onResume() {
        super.onResume()
        preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(this)
    }

    override fun onPause() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(this)
        super.onPause()
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences, key: String?) {
        VeilView.update(context)
    }

    private fun pickImage() {
        val intent =
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
        startActivityForResult(intent, REQUEST_IMAGE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_IMAGE) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        val uri: Uri = data?.data?.takeIf { resultCode == Activity.RESULT_OK } ?: return
        val appContext = context.applicationContext
        executor.execute {
            val ok = CustomPattern.import(appContext, uri)
            activity?.runOnUiThread { onImageImported(ok) }
        }
    }

    private fun onImageImported(ok: Boolean) {
        if (!ok) {
            Toast.makeText(context, R.string.veilview_custom_image_failed, Toast.LENGTH_SHORT)
                .show()
            return
        }
        VeilView.prefs(context)
            .edit()
            .putLong(VeilView.KEY_CUSTOM_VERSION, System.currentTimeMillis())
            .apply()
        patternPreference.value = VeilView.CUSTOM_PATTERN.toString()
        customImagePreference.isVisible = true
    }

    companion object {
        private const val KEY_CUSTOM_IMAGE = "veilview_custom_image"
        private const val REQUEST_IMAGE = 1
    }
}
