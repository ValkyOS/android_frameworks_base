/* SPDX-License-Identifier: Apache-2.0 */
package com.android.systemui.battery;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewParent;
import com.android.systemui.statusbar.phone.PhoneStatusBarView;

/** The status bar owns the cutout's visibility and height, even with Atelier off. */
public final class ValkyBar extends View {
    private static final String KEY = "valky_atelier_bar";
    private static final long DISPLAY_MS = 4000;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mBolt = new Path();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mTimeout = this::dismiss;
    private int mOriginalWidth;
    private int mWing;
    private int mConnection = -1;
    private float mLevel;
    private boolean mShowing;
    private ValkyMusic mMusic;

    private boolean musical() {
        return !mShowing && mMusic != null && mMusic.visible();
    }

    void updateCapsule() {
        boolean interactive = musical() && mOriginalWidth > 0;
        setClickable(interactive);
        setFocusable(interactive);
        setImportantForAccessibility(interactive ? IMPORTANT_FOR_ACCESSIBILITY_YES
                : IMPORTANT_FOR_ACCESSIBILITY_NO);
        setContentDescription(interactive ? mMusic.description() : null);
        resize();
    }

    private void listenForMusic() {
        if (mMusic != null) {
            mMusic.stop();
            mMusic = null;
        }
        // Only the unlocked status bar has interactive music. The lock screen keeps charging.
        ViewParent parent = getParent();
        if (parent != null && parent.getParent() instanceof PhoneStatusBarView
                && Settings.Secure.getIntForUser(getContext().getContentResolver(),
                        ValkyMusic.KEY, 0, UserHandle.USER_CURRENT) == 1) {
            mMusic = new ValkyMusic(this);
            mMusic.start();
        }
        updateCapsule();
    }

    private final ContentObserver mMusicSetting = new ContentObserver(mHandler) {
        @Override public void onChange(boolean selfChange) {
            if (isAttachedToWindow()) listenForMusic();
        }
    };

    public ValkyBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        setOnClickListener(v -> {
            if (musical()) mMusic.open();
        });
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        mBolt.moveTo(2, -8);
        mBolt.lineTo(-5, 1);
        mBolt.lineTo(-1, 1);
        mBolt.lineTo(-2, 8);
        mBolt.lineTo(5, -1);
        mBolt.lineTo(1, -1);
        mBolt.close();
    }

    /** Called by both status bar layouts when the system recalculates the cutout. */
    public int widthForCutout(int original, int physical) {
        mOriginalWidth = original;
        mWing = Math.round(30 * getResources().getDisplayMetrics().density)
                + Math.max(0, physical - original + 1) / 2;
        return currentWidth();
    }

    private int currentWidth() {
        return (mShowing || musical()) && mOriginalWidth > 0 ? mOriginalWidth + 2 * mWing : mOriginalWidth;
    }

    private void resize() {
        if (mOriginalWidth > 0 && getLayoutParams().width != currentWidth()) {
            getLayoutParams().width = currentWidth();
            requestLayout();
        }
        invalidate();
    }

    private void dismiss() {
        mHandler.removeCallbacks(mTimeout);
        if (!mShowing) return;
        mShowing = false;
        animate().cancel();
        setAlpha(1f);
        updateCapsule();
    }

    private final ContentObserver mObserver = new ContentObserver(mHandler) {
        @Override public void onChange(boolean selfChange) {
            dismiss();
        }
    };

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!isAttachedToWindow()) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                if (mMusic != null) mMusic.stop();
                mMusic = null;
                updateCapsule();
                return;
            }
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())
                    || Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                listenForMusic();
                return;
            }
            if (Intent.ACTION_USER_SWITCHED.equals(intent.getAction())) {
                dismiss();
                listenForMusic();
                return;
            }
            int plug = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            if (plug < 0) return;
            int previous = mConnection;
            mConnection = plug;
            if (plug == 0) {
                dismiss();
                return;
            }
            // The initial sticky battery reading, including after rotation, is only a baseline.
            if (previous != 0 || isInitialStickyBroadcast() || !isAttachedToWindow()) return;
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
            if (scale <= 0 || level < 0 || level > scale) return;
            if (Settings.Secure.getIntForUser(getContext().getContentResolver(), KEY, 0,
                    UserHandle.USER_CURRENT) != 1) return;
            mLevel = (float) level / scale;
            mShowing = true;
            updateCapsule();
            if (ValueAnimator.areAnimatorsEnabled()) {
                setAlpha(0f);
                animate().alpha(1f).setDuration(180).start();
            }
            mHandler.postDelayed(mTimeout, DISPLAY_MS);
        }
    };

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0) {
            mPaint.setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{0xff124942, 0xff030609, 0xff030609, 0xff173845},
                    new float[]{0f, .34f, .66f, 1f}, Shader.TileMode.CLAMP));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        if ((!mShowing && !musical()) || mOriginalWidth <= 0 || getWidth() != currentWidth()) return;
        float unit = Math.min(getResources().getDisplayMetrics().density, getHeight() / 24f);
        if (unit <= 0) return;
        float half = getWidth() / (2f * unit);
        float radius = Math.min(half, getHeight() / (2f * unit));
        int save = canvas.save();
        canvas.translate(0, getHeight() * .5f);
        Shader gradient = mPaint.getShader();
        mPaint.setColor(0xff030609);
        canvas.drawRoundRect(0, -radius * unit, getWidth(), radius * unit,
                radius * unit, radius * unit, mPaint);
        mPaint.setShader(null);
        canvas.scale(unit, unit);
        if (musical()) {
            mMusic.draw(canvas, 2 * half);
            mPaint.setShader(gradient);
            canvas.restoreToCount(save);
            return;
        }
        canvas.translate(15, 0);
        mPaint.setColor(0xff85ffcc);
        canvas.drawPath(mBolt, mPaint);
        canvas.translate(2 * half - 30, 0);
        mPaint.setColor(0xff50717c);
        canvas.drawRoundRect(-9, -2, 9, 2, 2, 2, mPaint);
        mPaint.setColor(0xff85ffcc);
        canvas.drawRoundRect(-9, -2, -9 + 18 * mLevel, 2, 2, 2, mPaint);
        mPaint.setShader(gradient);
        canvas.restoreToCount(save);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mConnection = -1;
        getContext().getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(ValkyMusic.KEY), false, mMusicSetting, UserHandle.USER_ALL);
        listenForMusic();
        getContext().getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KEY),
                false, mObserver, UserHandle.USER_ALL);
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        filter.addAction(Intent.ACTION_USER_SWITCHED);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        getContext().registerReceiver(mReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
    }

    @Override protected void onDetachedFromWindow() {
        getContext().getContentResolver().unregisterContentObserver(mMusicSetting);
        if (mMusic != null) mMusic.stop();
        mMusic = null;
        getContext().unregisterReceiver(mReceiver);
        getContext().getContentResolver().unregisterContentObserver(mObserver);
        dismiss();
        super.onDetachedFromWindow();
    }
}
