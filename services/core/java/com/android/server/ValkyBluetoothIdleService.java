/*
 * Copyright (C) 2026 The ValkyOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.server;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Slog;

import java.util.List;

/**
 * An optional device-wide timer. All callbacks and alarm changes use the same
 * background looper. The foreground user can change while the alarm is pending.
 *
 * Inspired by GrapheneOS BluetoothAutoOff and DelayedConditionalAction.
 * Keep both the alarm identity and the elapsed deadline: cancelling an alarm
 * cannot withdraw a callback that has already been sent to its handler.
 */
public final class ValkyBluetoothIdleService extends SystemService {
    private static final String TAG = "ValkyBluetoothIdle";
    private static final String KEY = "valky_bluetooth_auto_off_ms";
    private final Context mContext;
    private Handler mHandler;
    private AlarmManager mAlarms;
    private BluetoothManager mBluetooth;
    private AlarmManager.OnAlarmListener mAlarm;
    private long mDeadline;

    public ValkyBluetoothIdleService(Context context) {
        super(context);
        mContext = context.createAttributionContext(TAG);
    }

    @Override public void onStart() {}

    @Override
    public void onBootPhase(int phase) {
        if (phase != PHASE_BOOT_COMPLETED
                || !mContext.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)) {
            return;
        }
        mAlarms = mContext.getSystemService(AlarmManager.class);
        mBluetooth = mContext.getSystemService(BluetoothManager.class);
        if (mBluetooth == null || mAlarms == null) return;
        HandlerThread thread = new HandlerThread(TAG, android.os.Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        mHandler = new Handler(thread.getLooper());
        IntentFilter events = new IntentFilter();
        events.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        events.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        events.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        events.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        events.addAction(Intent.ACTION_USER_SWITCHED);
        events.addAction(UserManager.ACTION_USER_RESTRICTIONS_CHANGED);
        mContext.registerReceiverAsUser(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                // A connect/disconnect pair may have completed before delivery.
                restart();
            }
        }, UserHandle.ALL, events, null, mHandler);
        mContext.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY),
                false, new ContentObserver(mHandler) {
                    @Override public void onChange(boolean selfChange) {
                        restart();
                    }
                });
        mHandler.post(this::restart);
    }

    private int delayFor(int user) {
        int delay = Settings.Global.getInt(mContext.getContentResolver(), KEY, 0);
        if (delay <= 0 || delay > 3_600_000) return 0;
        UserManager um = mContext.getSystemService(UserManager.class);
        UserHandle handle = UserHandle.of(user);
        if (um == null || um.hasUserRestrictionForUser(UserManager.DISALLOW_CONFIG_BLUETOOTH, handle)
                || um.hasUserRestrictionForUser(UserManager.DISALLOW_BLUETOOTH, handle)) {
            return 0;
        }
        return delay;
    }

    private boolean idle(BluetoothAdapter adapter) {
        if (adapter == null || !adapter.isEnabled()
                || adapter.getConnectionState() != BluetoothAdapter.STATE_DISCONNECTED) {
            return false;
        }
        // A BLE-only peripheral can be invisible to getConnectionState().
        List<BluetoothDevice> gatt = mBluetooth.getConnectedDevices(BluetoothProfile.GATT);
        if (gatt == null || !gatt.isEmpty()) return false;
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            if (device.isConnected()) return false;
        }
        return true;
    }

    private void restart() {
        if (mAlarm != null) {
            mAlarms.cancel(mAlarm);
            mAlarm = null;
        }
        try {
            int user = ActivityManager.getCurrentUser();
            int delay = delayFor(user);
            if (delay == 0 || !idle(mBluetooth.getAdapter())) return;
            mDeadline = SystemClock.elapsedRealtime() + delay;
            mAlarm = new AlarmManager.OnAlarmListener() {
                @Override public void onAlarm() {
                    if (this != mAlarm) return;
                    expire(user, delay);
                }
            };
            mAlarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, mDeadline,
                    TAG, mAlarm, mHandler);
        } catch (RuntimeException e) {
            mAlarm = null;
            Slog.w(TAG, "Bluetooth idle check unavailable", e);
        }
    }

    private void expire(int user, int delay) {
        mAlarm = null;
        try {
            if (ActivityManager.getCurrentUser() != user || delayFor(user) != delay
                    || SystemClock.elapsedRealtime() < mDeadline) {
                restart();
                return;
            }
            BluetoothAdapter adapter = mBluetooth.getAdapter();
            if (idle(adapter) && user == ActivityManager.getCurrentUser()
                    && delayFor(user) == delay && !adapter.disable()) {
                restart();
            }
        } catch (RuntimeException e) {
            Slog.w(TAG, "Bluetooth changed during the idle check", e);
        }
    }
}
