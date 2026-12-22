/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.fingerprint;

import android.os.Bundle;

import androidx.preference.ListPreference;
import androidx.preference.PreferenceFragmentCompat;

import org.lineageos.settings.R;

public class FingerprintGesturesFragment extends PreferenceFragmentCompat {

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setPreferencesFromResource(R.xml.fingerprint_gestures, rootKey);

        for (String key : new String[] {
                FingerprintGestures.KEY_SINGLE_TAP, FingerprintGestures.KEY_HOLD,
                FingerprintGestures.KEY_SWIPE_LEFT, FingerprintGestures.KEY_SWIPE_RIGHT}) {
            ListPreference pref = findPreference(key);
            pref.setOnPreferenceChangeListener((p, value) -> {
                // Apply after the new value is saved
                getListView().post(() -> FingerprintGestures.apply(getContext()));
                return true;
            });
        }
    }
}
