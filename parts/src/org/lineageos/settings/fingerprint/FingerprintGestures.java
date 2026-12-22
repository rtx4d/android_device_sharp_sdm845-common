/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.fingerprint;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import androidx.preference.PreferenceManager;

public final class FingerprintGestures {

    private static final String TAG = "FingerprintGestures";

    static final String KEY_SINGLE_TAP = "fp_gesture_single_tap";
    static final String KEY_HOLD = "fp_gesture_hold";
    static final String KEY_SWIPE_LEFT = "fp_gesture_swipe_left";
    static final String KEY_SWIPE_RIGHT = "fp_gesture_swipe_right";

    // The sensor is mounted rotated, the HAL calls a horizontal swipe a vertical one.
    private static final String[] KEYS = {KEY_SINGLE_TAP, KEY_HOLD, KEY_SWIPE_LEFT, KEY_SWIPE_RIGHT};
    private static final int[] TRIGGERS = {
        FingerprintNavigation.EVENT_SINGLE_CLICK,
        FingerprintNavigation.EVENT_HOLD_CLICK,
        FingerprintNavigation.EVENT_SLIDE_UP,
        FingerprintNavigation.EVENT_SLIDE_DOWN,
    };
    // Gestures without a setting, they must not send keys either
    private static final int[] UNUSED_TRIGGERS = {
        FingerprintNavigation.EVENT_SLIDE_LEFT,
        FingerprintNavigation.EVENT_SLIDE_RIGHT,
        FingerprintNavigation.EVENT_DOUBLE_CLICK,
    };

    private static final long RECONNECT_DELAY_MS = 2000;

    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static FingerprintNavigation sNavigation;

    private FingerprintGestures() {}

    /** Hide the settings on devices without FPC navigation and apply the saved gestures. */
    public static void init(Context context) {
        Context appContext = context.getApplicationContext();
        boolean supported = FingerprintNavigation.get() != null;
        appContext.getPackageManager().setComponentEnabledSetting(
                new ComponentName(appContext, FingerprintGesturesActivity.class),
                supported ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        if (supported) apply(appContext);
    }

    static void apply(Context context) {
        FingerprintNavigation navigation = connect(context);
        if (navigation == null) {
            sHandler.postDelayed(() -> apply(context), RECONNECT_DELAY_MS);
            return;
        }

        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        boolean enabled = false;
        try {
            for (int i = 0; i < KEYS.length; i++) {
                int action = Integer.parseInt(prefs.getString(KEYS[i], "0"));
                navigation.setTriggerEvent(TRIGGERS[i], action);
                if (action != FingerprintNavigation.EVENT_NONE) enabled = true;
            }
            for (int trigger : UNUSED_TRIGGERS) {
                navigation.setTriggerEvent(trigger, FingerprintNavigation.EVENT_NONE);
            }
            navigation.setNavigation(enabled);
        } catch (RemoteException e) {
            Log.e(TAG, "Failed to configure the fingerprint gestures", e);
        }
    }

    private static synchronized FingerprintNavigation connect(Context context) {
        if (sNavigation != null) return sNavigation;
        sNavigation = FingerprintNavigation.get();
        if (sNavigation == null) {
            Log.w(TAG, "Fingerprint navigation service not available");
            return null;
        }
        // The HAL forgets the configuration when it restarts
        sNavigation.linkToDeath(cookie -> {
            synchronized (FingerprintGestures.class) {
                sNavigation = null;
            }
            sHandler.postDelayed(() -> apply(context), RECONNECT_DELAY_MS);
        });
        return sNavigation;
    }
}
