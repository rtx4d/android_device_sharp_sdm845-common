/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings.fingerprint;

import android.os.HwBinder;
import android.os.HwParcel;
import android.os.IHwBinder;
import android.os.RemoteException;

import java.util.NoSuchElementException;

/**
 * Minimal client of com.fingerprints.extension@1.0::IFingerprintNavigation,
 * served by the FPC fingerprint HAL. While navigation is enabled the HAL
 * reports finger gestures as keys through its "uinput-fpc" input device.
 */
final class FingerprintNavigation {

    private static final String DESCRIPTOR =
            "com.fingerprints.extension@1.0::IFingerprintNavigation";

    private static final int TRANSACTION_SET_NAVIGATION = 1;
    private static final int TRANSACTION_SET_TRIGGER_EVENT = 5;

    // NavigationEvent of the HAL
    static final int EVENT_NONE = 0;
    static final int EVENT_SINGLE_CLICK = 1; // HOME key
    static final int EVENT_HOLD_CLICK = 2; // ASSIST key
    static final int EVENT_SLIDE_UP = 3;
    static final int EVENT_SLIDE_DOWN = 4;
    static final int EVENT_SLIDE_LEFT = 5; // APP_SWITCH key
    static final int EVENT_SLIDE_RIGHT = 6; // BACK key
    static final int EVENT_DOUBLE_CLICK = 7;

    private final IHwBinder mBinder;

    private FingerprintNavigation(IHwBinder binder) {
        mBinder = binder;
    }

    static FingerprintNavigation get() {
        try {
            IHwBinder binder = HwBinder.getService(DESCRIPTOR, "default");
            return binder != null ? new FingerprintNavigation(binder) : null;
        } catch (RemoteException | NoSuchElementException e) {
            return null;
        }
    }

    boolean linkToDeath(IHwBinder.DeathRecipient recipient) {
        return mBinder.linkToDeath(recipient, 0);
    }

    void setNavigation(boolean enabled) throws RemoteException {
        HwParcel request = new HwParcel();
        request.writeInterfaceToken(DESCRIPTOR);
        request.writeBool(enabled);
        transact(TRANSACTION_SET_NAVIGATION, request);
    }

    /** Make the HAL handle the {@code trigger} gesture as the {@code substitute} one. */
    void setTriggerEvent(int trigger, int substitute) throws RemoteException {
        HwParcel request = new HwParcel();
        request.writeInterfaceToken(DESCRIPTOR);
        request.writeInt32(trigger);
        request.writeInt32(substitute);
        transact(TRANSACTION_SET_TRIGGER_EVENT, request);
    }

    private void transact(int code, HwParcel request) throws RemoteException {
        HwParcel reply = new HwParcel();
        try {
            mBinder.transact(code, request, reply, 0);
            reply.verifySuccess();
            request.releaseTemporaryStorage();
        } finally {
            reply.release();
        }
    }
}
