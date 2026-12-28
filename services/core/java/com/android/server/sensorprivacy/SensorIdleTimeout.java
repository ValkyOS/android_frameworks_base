// SPDX-License-Identifier: Apache-2.0
package com.android.server.sensorprivacy;

import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.content.ContentResolver;
import android.database.ContentObserver;
import android.hardware.SensorPrivacyManager;
import android.net.Uri;
import android.os.Handler;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;

import java.util.List;

/** One idle interval per sensor, serialized on SensorPrivacyService's handler. */
final class SensorIdleTimeout implements AppOpsManager.OnOpActiveChangedListener {
    interface Policy {
        int currentUser();
        boolean allowed(int userId, int sensor);
        boolean inCall();
        void block(int userId, int sensor);
    }

    private final Handler mHandler;
    private final AlarmManager mAlarms;
    private final AppOpsManager mOps;
    private final ContentResolver mResolver;
    private final Policy mPolicy;
    private final int mSensor;
    private final String mKey;
    private final int[] mCodes;
    private final String[] mNames;
    private int mUser = UserHandle.USER_NULL;
    private int mMinutes;
    private boolean mWatching;
    private boolean mWaitingForUnlock;
    private AlarmManager.OnAlarmListener mPending;

    SensorIdleTimeout(Handler handler, AlarmManager alarms, AppOpsManager ops,
            ContentResolver resolver, Policy policy, int sensor, String key, int... codes) {
        mHandler = handler;
        mAlarms = alarms;
        mOps = ops;
        mResolver = resolver;
        mPolicy = policy;
        mSensor = sensor;
        mKey = key;
        mCodes = codes;
        mNames = new String[codes.length];
        for (int i = 0; i < codes.length; i++) {
            mNames[i] = AppOpsManager.opToPublicName(codes[i]);
        }
        resolver.registerContentObserver(Settings.Secure.getUriFor(key), false,
                new ContentObserver(handler) {
                    @Override
                    public void onChange(boolean selfChange, Uri uri, int userId) {
                        if (userId == mPolicy.currentUser() || userId == UserHandle.USER_ALL) {
                            reload();
                        }
                    }
                }, UserHandle.USER_ALL);
        reload();
    }

    private int minutes(int user) {
        if (user < 0) return 0;
        int value = Settings.Secure.getIntForUser(mResolver, mKey, 0, user);
        return switch (value) {
            case 1, 5, 10, 15, 30 -> value;
            default -> 0;
        };
    }

    void reload() {
        mUser = mPolicy.currentUser();
        mMinutes = minutes(mUser);
        onToggleChanged();
    }

    void onToggleChanged() {
        cancel();
        boolean watch = mMinutes > 0 && mUser == mPolicy.currentUser()
                && mPolicy.allowed(mUser, mSensor);
        if (watch != mWatching) {
            mWatching = watch;
            if (watch) {
                mOps.startWatchingActive(mNames, command -> mHandler.post(command), this);
            } else {
                mOps.stopWatchingActive(this);
            }
        }
        // An app may already have been recording when the user selected a delay.
        if (watch && !inCall() && !running()) schedule();
    }

    @Override
    public void onOpActiveChanged(String op, int uid, String packageName, boolean active) {
        if (!mWatching) return;
        cancel();
        // Multiple packages or attribution tags can hold the same sensor concurrently.
        if (!active && !inCall() && !running()) schedule();
    }

    private boolean inCall() {
        return mSensor == SensorPrivacyManager.Sensors.MICROPHONE && mPolicy.inCall();
    }

    private boolean running() {
        List<AppOpsManager.PackageOps> packages = mOps.getPackagesForOps(mCodes);
        if (packages == null) return false;
        for (AppOpsManager.PackageOps pkg : packages) {
            for (AppOpsManager.OpEntry op : pkg.getOps()) {
                if (op.isRunning()) return true;
            }
        }
        return false;
    }

    private void cancel() {
        mWaitingForUnlock = false;
        if (mPending != null) {
            mAlarms.cancel(mPending);
            mPending = null;
        }
    }

    private void schedule() {
        // A cancelled callback can already be queued. Give each deadline its own identity.
        mPending = new AlarmManager.OnAlarmListener() {
            @Override
            public void onAlarm() {
                if (mPending != this) return;
                mPending = null;
                expire();
            }
        };
        mAlarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + 60_000L * mMinutes,
                "ValkySensorIdle-" + mSensor, command -> mHandler.post(command), null, mPending);
    }

    void onUnlock() {
        if (mWaitingForUnlock) expire();
    }

    private void expire() {
        mWaitingForUnlock = false;
        if (!mWatching || mUser != mPolicy.currentUser() || minutes(mUser) != mMinutes
                || !mPolicy.allowed(mUser, mSensor) || inCall() || running()) return;
        // The normal toggle path checks authentication, enterprise restrictions and emergencies.
        mWaitingForUnlock = true;
        mPolicy.block(mUser, mSensor);
    }
}
