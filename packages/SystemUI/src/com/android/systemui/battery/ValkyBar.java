/* SPDX-License-Identifier: Apache-2.0 */
package com.android.systemui.battery;

import static com.android.systemui.battery.ValkyActivities.*;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.os.SystemClock;
import android.graphics.Color;
import android.graphics.Typeface;
import java.util.Locale;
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

import com.android.keyguard.KeyguardUpdateMonitor;
import com.android.keyguard.KeyguardUpdateMonitorCallback;
import com.android.systemui.Dependency;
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
    private int mPhysical;
    private final Paint mRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mConnection = -1;
    private float mLevel;
    private boolean mShowing;
    private ValkyMusic mMusic;

    private static final String[] PREFS = {"valky_atelier_timer", "valky_atelier_watch",
            "valky_atelier_record", "valky_atelier_priority", "valky_atelier_accent",
            "valky_atelier_motion", KEY + "_width", KEY + "_glow"};
    private final Runnable mRefresh = this::updateCapsule;
    private final int[] mPrefs = new int[PREFS.length];
    private int mUser;
    private int mMode;

    // Main thread. Lock screen and unlocked layouts can overlap during a transition.
    private static final android.util.ArraySet<ValkyBar> sRecordingBars =
            new android.util.ArraySet<>();
    private static final kotlinx.coroutines.flow.MutableStateFlow<Boolean> sRecordingVisible =
            kotlinx.coroutines.flow.StateFlowKt.MutableStateFlow(false);

    public static kotlinx.coroutines.flow.StateFlow<Boolean> recordingVisible() {
        return sRecordingVisible;
    }

    private void reportRecording(boolean visible) {
        if (visible ? sRecordingBars.add(this) : sRecordingBars.remove(this)) {
            sRecordingVisible.setValue(!sRecordingBars.isEmpty());
        }
    }
    private int mAccent = 0xff85ffcc;
    private Time mTime;
    private float mExpansion;
    private ValueAnimator mTransition;
    private final Paint mDigits = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String mDigitsText = "";
    private String mHours = "";
    private final ContentObserver mOptions = new ContentObserver(mHandler) {
        @Override public void onChange(boolean selfChange) {
            if (isAttachedToWindow()) loadOptions();
        }
    };

    private void loadOptions() {
        mUser = ActivityManager.getCurrentUser();
        for (int i = 0; i < PREFS.length; i++) {
            mPrefs[i] = Settings.Secure.getIntForUser(getContext().getContentResolver(),
                    PREFS[i], 0, mUser);
        }
        mAccent = mPrefs[4] == 0 ? 0xff85ffcc : mPrefs[4] | 0xff000000;
        if (Color.luminance(mAccent) < .21f) {
            mAccent = Color.rgb(110 + Color.red(mAccent) / 2,
                    110 + Color.green(mAccent) / 2, 110 + Color.blue(mAccent) / 2);
        }
        refreshGradient(getWidth());
        updateCapsule();
    }

    int accent() { return mAccent; }
    boolean motion() { return mPrefs[5] == 0 && ValueAnimator.areAnimatorsEnabled(); }
    private boolean musical() { return mMode == MUSIC && mMusic != null; }

    private void expand(boolean show) {
        if (mTransition != null) mTransition.cancel();
        float end = show ? 1f : 0f;
        if (!motion() || !isShown() || !isAttachedToWindow() || mExpansion == end) {
            mExpansion = end;
            resize();
            return;
        }
        mTransition = ValueAnimator.ofFloat(mExpansion, end);
        mTransition.setDuration(show ? 230 : 170);
        mTransition.addUpdateListener(a -> {
            mExpansion = (float) a.getAnimatedValue();
            resize();
        });
        mTransition.start();
    }

    void updateCapsule() {
        mHandler.removeCallbacks(mRefresh);
        long now = SystemClock.elapsedRealtime();
        Time timer = mPrefs[0] == 1 ? find(mUser, TIMER, now) : null;
        Time watch = mPrefs[1] == 1 ? find(mUser, WATCH, now) : null;
        Time rec = mPrefs[2] == 1 ? find(mUser, RECORD, now) : null;
        int old = mMode;
        mMode = pick(mShowing, mMusic != null && mMusic.visible(), timer, watch, rec, mPrefs[3]);
        mTime = mMode == TIMER ? timer : mMode == WATCH ? watch : mMode == RECORD ? rec : null;
        if (mTime != null) {
            long sec = mTime.seconds(now);
            mHours = sec >= 3600 ? (sec / 3600) + "h" : "";
            mDigitsText = String.format(Locale.ROOT, "%02d:%02d", sec / 60 % 60, sec % 60);
            if (!mTime.paused && isShown() && isAttachedToWindow()) {
                long delta = Math.floorMod(now - mTime.base, 1000L);
                mHandler.postDelayed(mRefresh, 1001 - delta);
            }
        }
        if (mMode != RECORD) reportRecording(false);
        if ((old == NONE) != (mMode == NONE)) expand(mMode != NONE);
        boolean interactive = musical() && mOriginalWidth > 0;
        setClickable(interactive);
        setFocusable(interactive);
        setImportantForAccessibility(interactive ? IMPORTANT_FOR_ACCESSIBILITY_YES
                : IMPORTANT_FOR_ACCESSIBILITY_NO);
        setContentDescription(interactive ? mMusic.description() : null);
        resize();
    }

    private KeyguardUpdateMonitor mKeyguard;
    private int mRetries;
    private final Runnable mReconnect = this::connectMusic;
    private final KeyguardUpdateMonitorCallback mLockEvents = new KeyguardUpdateMonitorCallback() {
        @Override public void onKeyguardVisibilityChanged(boolean visible) {
            if (visible) stopMusic();
            else requestMusic();
        }

        @Override public void onKeyguardDismissAnimationFinished() {
            requestMusic();
        }
    };

    private void stopMusic() {
        mHandler.removeCallbacks(mReconnect);
        if (mMusic == null) return;
        mMusic.stop();
        mMusic = null;
        updateCapsule();
    }

    private void listenForMusic() {
        stopMusic();
        ViewParent parent = getParent();
        boolean enabled = parent != null && parent.getParent() instanceof PhoneStatusBarView
                && Settings.Secure.getIntForUser(getContext().getContentResolver(),
                        ValkyMusic.KEY, 0, UserHandle.USER_CURRENT) == 1;
        if (enabled && mKeyguard == null) {
            mKeyguard = Dependency.get(KeyguardUpdateMonitor.class);
            mKeyguard.registerCallback(mLockEvents);
        } else if (!enabled && mKeyguard != null) {
            mKeyguard.removeCallback(mLockEvents);
            mKeyguard = null;
        }
        if (enabled) requestMusic();
        updateCapsule();
    }

    private void requestMusic() {
        if (mKeyguard == null || mMusic != null) return;
        mHandler.removeCallbacks(mReconnect);
        mRetries = 0;
        mHandler.post(mReconnect);
    }

    private void connectMusic() {
        if (!isAttachedToWindow() || mKeyguard == null || mMusic != null) return;
        // KeyguardManager can still report locked during the final unlock callbacks.
        ValkyMusic candidate = new ValkyMusic(this);
        if (candidate.start()) {
            mMusic = candidate;
        } else if (mRetries < 4) {
            mHandler.postDelayed(mReconnect, 150L << mRetries++);
        }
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
        if (original <= 0) reportRecording(false);
        mOriginalWidth = original;
        mPhysical = Math.max(original, physical);
        return currentWidth();
    }

    // Only resize the wings. The physical camera stays clear at every setting.
    private int currentWidth() {
        if (mOriginalWidth <= 0) return mOriginalWidth;
        int percent = mPrefs[6] == 0 ? 92 : Math.max(70, Math.min(100, mPrefs[6]));
        float dp = getResources().getDisplayMetrics().density;
        int wing = Math.round(30 * dp * percent / 92f);
        return mOriginalWidth + 2 * Math.round((wing +
                (mPhysical - mOriginalWidth + 1) / 2) * mExpansion);
    }

    private void drawRim(Canvas canvas, float radius) {
        if (mPrefs[7] != 1 || mMode == NONE || mExpansion < .96f) return;
        boolean animate = motion() && isShown() && getWindowVisibility() == VISIBLE
                && getDisplay() != null && getDisplay().getState() == android.view.Display.STATE_ON;
        double phase = SystemClock.uptimeMillis() * Math.PI / 1600;
        float alpha = animate ? (float) (.72 + .27 * Math.sin(phase)) : .88f;
        mRim.setStyle(Paint.Style.STROKE);
        mRim.setColor(mMode == RECORD ? 0xffff686b : mAccent);
        float d = getResources().getDisplayMetrics().density;
        for (int i = 5; i >= 0; i--) {
            float stroke = (1.2f + i * 2) * d;
            mRim.setStrokeWidth(stroke);
            mRim.setAlpha(Math.round(alpha * (i == 0 ? 245 : 38f / i)));
            float inset = .65f * d;
            canvas.drawRoundRect(inset, inset - radius, getWidth() - inset, radius - inset,
                    radius, radius, mRim);
        }
        if (animate) postInvalidateDelayed(64);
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
                stopMusic();
                return;
            }
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())
                    || Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                requestMusic();
                return;
            }
            if (Intent.ACTION_USER_SWITCHED.equals(intent.getAction())) {
                dismiss();
                loadOptions();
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
            if (motion()) {
                setAlpha(0f);
                animate().alpha(1f).setDuration(180).start();
            }
            mHandler.postDelayed(mTimeout, DISPLAY_MS);
        }
    };

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        refreshGradient(w);
    }

    private void refreshGradient(int w) {
        if (w > 0) {
            mPaint.setShader(new LinearGradient(0, 0, w, 0,
                    new int[]{mPrefs[4] == 0 ? 0xff124942 : (0xff000000 | ((mAccent & 0xfcfcfc) >> 2)),
                            0xff030609, 0xff030609, 0xff173845},
                    new float[]{0f, .34f, .66f, 1f}, Shader.TileMode.CLAMP));
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        // Only the main status bar owns the native recording chip.
        ViewParent parent = getParent();
        reportRecording(parent != null && parent.getParent() instanceof PhoneStatusBarView
                && mMode == RECORD && mExpansion >= .96f && mOriginalWidth > 0
                && getWidth() > mOriginalWidth && getHeight() > 0 && isShown()
                && isAttachedToWindow() && getWindowVisibility() == VISIBLE);
        if (mExpansion <= 0 || mOriginalWidth <= 0 || getWidth() <= mOriginalWidth) return;
        float unit = Math.min(getResources().getDisplayMetrics().density, getHeight() / 24f);
        // Fit artwork, time and recording indicator in narrower wings.
        if (mExpansion >= .96f) unit = Math.min(unit, (getWidth() - mPhysical) / 60f);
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
        drawRim(canvas, radius * unit);
        canvas.scale(unit, unit);
        if (mMode == NONE || mExpansion < .96f) {
            mPaint.setShader(gradient);
            canvas.restoreToCount(save);
            return;
        }
        if (mTime != null) {
            drawTime(canvas, 2 * half);
            mPaint.setShader(gradient);
            canvas.restoreToCount(save);
            return;
        }
        if (musical()) {
            mMusic.draw(canvas, 2 * half);
            mPaint.setShader(gradient);
            canvas.restoreToCount(save);
            return;
        }
        canvas.translate(15, 0);
        mPaint.setColor(mAccent);
        canvas.drawPath(mBolt, mPaint);
        canvas.translate(2 * half - 30, 0);
        mPaint.setColor(0xff50717c);
        canvas.drawRoundRect(-9, -2, 9, 2, 2, 2, mPaint);
        mPaint.setColor(mAccent);
        canvas.drawRoundRect(-9, -2, -9 + 18 * mLevel, 2, 2, 2, mPaint);
        mPaint.setShader(gradient);
        canvas.restoreToCount(save);
    }

    private void drawTime(Canvas c, float width) {
        mDigits.setColor(mMode == RECORD ? 0xffff686b : mAccent);
        mDigits.setTypeface(Typeface.DEFAULT_BOLD);
        mDigits.setTextAlign(Paint.Align.CENTER);
        mDigits.setStyle(Paint.Style.FILL);
        mDigits.setTextSize(12);
        if (!mHours.isEmpty()) {
            mDigits.setTextScaleX(Math.min(1f, 25f / mDigits.measureText(mHours)));
            c.drawText(mHours, 15, 4, mDigits);
            if (mTime.paused) c.drawLine(8, 6, 22, 6, mDigits);
        } else if (mTime.paused) {
            c.drawRoundRect(10, -6, 13, 6, 1, 1, mDigits);
            c.drawRoundRect(17, -6, 20, 6, 1, 1, mDigits);
        } else if (mMode == RECORD) {
            c.drawCircle(15, 0, 5, mDigits);
        } else {
            mDigits.setStrokeWidth(1.6f);
            mDigits.setStyle(Paint.Style.STROKE);
            c.drawCircle(15, 0, 6, mDigits);
            if (mMode == WATCH) {
                c.drawLine(12, -8, 18, -8, mDigits);
                c.drawLine(15, 0, 18, -3, mDigits);
            } else {
                c.drawLine(15, -4, 15, 0, mDigits);
                c.drawLine(15, 0, 18, 2, mDigits);
            }
        }
        mDigits.setStyle(Paint.Style.FILL);
        mDigits.setColor(Color.WHITE);
        mDigits.setTextScaleX(1f);
        mDigits.setTextScaleX(Math.min(1f, 28f / mDigits.measureText(mDigitsText)));
        c.drawText(mDigitsText, width - 15, 4, mDigits);
        mDigits.setTextScaleX(1f);
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible) reportRecording(false);
        if (visible) updateCapsule();
        else mHandler.removeCallbacks(mRefresh);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        mConnection = -1;
        for (String key : PREFS) {
            getContext().getContentResolver().registerContentObserver(Settings.Secure.getUriFor(key),
                    false, mOptions, UserHandle.USER_ALL);
        }
        ValkyActivities.listen(mRefresh);
        loadOptions();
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
        reportRecording(false);
        getContext().getContentResolver().unregisterContentObserver(mMusicSetting);
        if (mKeyguard != null) {
            mKeyguard.removeCallback(mLockEvents);
            mKeyguard = null;
        }
        stopMusic();
        getContext().unregisterReceiver(mReceiver);
        getContext().getContentResolver().unregisterContentObserver(mObserver);
        dismiss();
        ValkyActivities.detach(mRefresh);
        getContext().getContentResolver().unregisterContentObserver(mOptions);
        mHandler.removeCallbacks(mRefresh);
        if (mTransition != null) mTransition.cancel();
        mMode = NONE;
        mExpansion = 0;
        super.onDetachedFromWindow();
    }
}
