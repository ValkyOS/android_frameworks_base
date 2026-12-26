/*
 * Copyright (C) 2015 The CyanogenMod Project
 * Copyright (C) 2017 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.systemui.qs.tiles;

import static com.android.internal.logging.MetricsLogger.VIEW_UNKNOWN;

import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.Vibrator;
import android.service.quicksettings.Tile;

import androidx.annotation.Nullable;

import com.android.internal.logging.MetricsLogger;
import com.android.systemui.animation.Expandable;
import com.android.systemui.dagger.qualifiers.Background;
import com.android.systemui.dagger.qualifiers.Main;
import com.android.systemui.plugins.ActivityStarter;
import com.android.systemui.plugins.FalsingManager;
import com.android.systemui.plugins.qs.QSTile.State;
import com.android.systemui.plugins.statusbar.StatusBarStateController;
import com.android.systemui.qs.QSHost;
import com.android.systemui.qs.QsEventLogger;
import com.android.systemui.qs.logging.QSLogger;
import com.android.systemui.qs.tileimpl.QSTileImpl;
import com.android.systemui.res.R;

import javax.inject.Inject;

/** Cycles the internal ringer mode, like the system volume dialog. */
public final class ValkySoundTile extends QSTileImpl<State> {
    public static final String TILE_SPEC = "valky_sound";
    private final AudioManager mAudio;
    private final boolean mVibrate;
    private boolean mListening;
    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            refreshState();
        }
    };

    @Inject
    public ValkySoundTile(
            QSHost host,
            QsEventLogger uiEventLogger,
            @Background Looper backgroundLooper,
            @Main Handler mainHandler,
            FalsingManager falsingManager,
            MetricsLogger metricsLogger,
            StatusBarStateController statusBarStateController,
            ActivityStarter activityStarter,
            QSLogger qsLogger) {
        super(host, uiEventLogger, backgroundLooper, mainHandler, falsingManager, metricsLogger,
                statusBarStateController, activityStarter, qsLogger);
        mAudio = mContext.getSystemService(AudioManager.class);
        Vibrator vibrator = mContext.getSystemService(Vibrator.class);
        mVibrate = vibrator != null && vibrator.hasVibrator();
    }

    @Override public State newTileState() { return new State(); }
    @Override public int getMetricsCategory() { return VIEW_UNKNOWN; }
    @Override public Intent getLongClickIntent() { return new Intent(Settings.ACTION_SOUND_SETTINGS); }
    @Override public CharSequence getTileLabel() { return mContext.getText(R.string.valky_sound_mode); }

    @Override
    protected void handleClick(@Nullable Expandable expandable) {
        int current = mAudio.getRingerModeInternal();
        int next = current == AudioManager.RINGER_MODE_SILENT ? AudioManager.RINGER_MODE_NORMAL
                : current == AudioManager.RINGER_MODE_NORMAL && mVibrate
                        ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_SILENT;
        try {
            mAudio.setRingerModeInternal(next);
        } catch (SecurityException denied) {
            android.util.Log.w("ValkySoundTile", "Ringer mode restricted", denied);
        }
        refreshState();
    }

    @Override
    protected void handleUpdateState(State state, Object arg) {
        int mode = mAudio.getRingerModeInternal();
        boolean silent = mode == AudioManager.RINGER_MODE_SILENT;
        boolean vibrate = mode == AudioManager.RINGER_MODE_VIBRATE;
        state.label = getTileLabel();
        state.secondaryLabel = mContext.getText(silent ? R.string.valky_sound_silent
                : vibrate ? R.string.valky_sound_vibrate : R.string.valky_sound_normal);
        state.icon = maybeLoadResourceIcon(silent ? R.drawable.ic_volume_ringer_mute
                : vibrate ? R.drawable.ic_volume_ringer_vibrate : R.drawable.ic_volume_ringer);
        state.state = silent ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE;
        state.contentDescription = state.label + ", " + state.secondaryLabel;
        state.expandedAccessibilityClassName = android.widget.Button.class.getName();
    }

    @Override
    protected void handleSetListening(boolean listening) {
        super.handleSetListening(listening);
        if (mListening == listening) return;
        mListening = listening;
        if (listening) {
            mContext.registerReceiver(mReceiver,
                    new IntentFilter(AudioManager.INTERNAL_RINGER_MODE_CHANGED_ACTION),
                    null, mHandler, Context.RECEIVER_NOT_EXPORTED);
            refreshState();
        } else {
            mContext.unregisterReceiver(mReceiver);
        }
    }
}
