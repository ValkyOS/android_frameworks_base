/*
 * Copyright (C) 2027 The ValkyOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.server;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.os.FileUtils;
import android.os.Handler;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Slog;

import com.android.internal.os.BackgroundThread;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Owner-only TCP default. All I/O and state transitions run on BackgroundThread. */
public final class ValkyTcpService extends SystemService {
    private static final String TAG = "ValkyTcp";
    private static final String KEY = "valky_tcp_congestion";
    private static final String REQUEST = "sys.valky.tcp.request";
    private static final String ACTIVE = "sys.valky.tcp.active";
    private static final String DIR = "/proc/sys/net/ipv4/";
    private static final String CUBIC = "cubic";
    private static final String BBR = "bbr";
    private static final int OWNER = UserHandle.USER_SYSTEM;
    private final Handler mHandler = BackgroundThread.getHandler();
    private final Runnable mVerify = this::reconcile;
    private String mPending;
    private int mChecks;

    public ValkyTcpService(Context context) {
        super(context);
    }

    @Override public void onStart() {}

    @Override
    public void onBootPhase(int phase) {
        if (phase != PHASE_ACTIVITY_MANAGER_READY) return;
        final ContentResolver cr = getContext().getContentResolver();
        final ContentObserver observer = new ContentObserver(mHandler) {
            @Override public void onChange(boolean selfChange) {
                reconcile();
            }
        };
        cr.registerContentObserver(Settings.Secure.getUriFor(KEY), false, observer, OWNER);
        cr.registerContentObserver(Settings.Global.getUriFor(
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED), false, observer, OWNER);
        getContext().registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                reconcile();
            }
        }, new IntentFilter(UserManager.ACTION_USER_RESTRICTIONS_CHANGED), null, mHandler);
        mHandler.post(this::reconcile);
    }

    private boolean canSelect(ContentResolver cr) {
        final UserManager users = getContext().getSystemService(UserManager.class);
        return Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
                && users != null && users.isUserAdmin(OWNER)
                && !users.hasUserRestrictionForUser(
                        UserManager.DISALLOW_DEBUGGING_FEATURES, UserHandle.SYSTEM);
    }

    private static String read(String name) throws IOException {
        return FileUtils.readTextFile(new File(DIR, name), 4096, null).trim();
    }

    private static void publish(String value) {
        if (!value.equals(SystemProperties.get(ACTIVE))) {
            SystemProperties.set(ACTIVE, value);
        }
    }

    private void reconcile() {
        mHandler.removeCallbacks(mVerify);
        try {
            final ContentResolver cr = getContext().getContentResolver();
            final String saved = Settings.Secure.getStringForUser(cr, KEY, OWNER);
            final String wanted = BBR.equals(saved) && canSelect(cr) ? BBR : CUBIC;
            if (saved != null && !wanted.equals(saved)) {
                Settings.Secure.putStringForUser(cr, KEY, null, OWNER);
            }
            final List<String> available = Arrays.asList(
                    read("tcp_available_congestion_control").split("\\s+"));
            final String current = read("tcp_congestion_control");
            if (!available.contains(CUBIC) || !available.contains(BBR)
                    || (!CUBIC.equals(current) && !BBR.equals(current))) {
                mPending = null;
                publish("unavailable");
                return;
            }
            // Never publish a requested value as the active algorithm before readback.
            publish(current);
            if (wanted.equals(current) && (mPending == null || wanted.equals(mPending))) {
                mPending = null;
                return;
            }
            // Supersede an outstanding request even when the old value is still visible.
            if (!wanted.equals(mPending)) {
                SystemProperties.set(REQUEST, wanted);
                mPending = wanted;
                mChecks = 0;
            }
            if (++mChecks <= 5) {
                mHandler.postDelayed(mVerify, 60L << (mChecks - 1));
                return;
            }
            mPending = null;
            Slog.w(TAG, "Could not apply " + wanted + ", kernel reports " + current);
            if (BBR.equals(wanted)) {
                Settings.Secure.putStringForUser(cr, KEY, null, OWNER);
            }
        } catch (IOException | RuntimeException e) {
            mPending = null;
            Slog.w(TAG, "TCP selector unavailable", e);
            try {
                publish("unavailable");
            } catch (RuntimeException ignored) {
                // An optional setting must never bring down system_server.
            }
        }
    }
}
