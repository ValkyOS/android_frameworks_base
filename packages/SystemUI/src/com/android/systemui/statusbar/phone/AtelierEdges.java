// SPDX-License-Identifier: Apache-2.0
package com.android.systemui.statusbar.phone;

import android.animation.ValueAnimator;
import android.app.NotificationManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;

/** Follows accepted heads-up notifications and system doze pulses. Never wakes the display. */
final class AtelierEdges {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Edge view;
    private String key;
    private int accent;
    private long pendingUntil;
    private final Runnable expire = this::clear;

    private static int read(Context context, String key) {
        return Settings.Secure.getIntForUser(context.getContentResolver(),
                "valky_atelier_edge" + key, 0, UserHandle.USER_CURRENT);
    }

    void alert(Context context, StatusBarNotification sbn, boolean waitForPulse) {
        clear();
        if (read(context, "") == 0 || sbn == null || !ValueAnimator.areAnimatorsEnabled()) return;
        key = sbn.getKey();
        accent = sbn.getNotification().color;
        if (waitForPulse) {
            pendingUntil = SystemClock.uptimeMillis() + 2000;
            handler.postDelayed(expire, 2000);
        } else {
            display(context);
        }
    }

    void onPulse(Context context) {
        if (pendingUntil > SystemClock.uptimeMillis()) display(context);
    }

    void dismiss(String dismissed) {
        if (key != null && key.equals(dismissed)) clear();
    }

    void clear() {
        handler.removeCallbacks(expire);
        pendingUntil = 0;
        key = null;
        if (view != null) {
            view.animation.cancel();
            try {
                view.getContext().getSystemService(WindowManager.class).removeViewImmediate(view);
            } catch (IllegalArgumentException ignored) {
                // Already detached during a display change.
            }
            view = null;
        }
    }

    private void display(Context context) {
        pendingUntil = 0;
        handler.removeCallbacks(expire);
        int mode = read(context, "");
        if (mode < 1 || mode > 3 || context.getSystemService(NotificationManager.class)
                .getCurrentInterruptionFilter() != NotificationManager.INTERRUPTION_FILTER_ALL) {
            clear();
            return;
        }
        int color = read(context, "_color");
        if (color == 0) {
            color = accent;
            if (color == 0 || Color.luminance(color) < .04f) color = 0xff8fbcff;
        }
        int width = Math.max(0, Math.min(2, read(context, "_thickness")));
        int ms = 1500 + 1000 * Math.max(0, Math.min(2, read(context, "_duration")));
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-1, -1,
                WindowManager.LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.setTitle("Valky Atelier edges");
        lp.gravity = Gravity.FILL;
        lp.setFitInsetsTypes(0);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTrustedOverlay();
        view = new Edge(context, mode, color | Color.BLACK, 3 + width * 2, ms);
        try {
            context.getSystemService(WindowManager.class).addView(view, lp);
            view.animation.start();
            handler.postDelayed(expire, ms + 32L);
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException
                | SecurityException error) {
            android.util.Log.w("AtelierEdges", "Unable to display edge animation", error);
            clear();
        }
    }

    private static final class Edge extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outline = new Path();
        private final Path trail = new Path();
        private final PathMeasure measure = new PathMeasure();
        final ValueAnimator animation = ValueAnimator.ofFloat(0, 1);
        private final int mode;

        Edge(Context context, int mode, int color, int width, int ms) {
            super(context);
            this.mode = mode;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(width * .5f * getResources().getDisplayMetrics().density);
            animation.setDuration(ms);
            animation.setInterpolator(new LinearInterpolator());
            animation.addUpdateListener(a -> invalidate());
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            float inset = paint.getStrokeWidth() / 2f;
            float radius = 30 * getResources().getDisplayMetrics().density;
            outline.rewind();
            outline.addRoundRect(new RectF(inset, inset, w - inset, h - inset),
                    radius, radius, Path.Direction.CW);
            measure.setPath(outline, true);
        }

        private void glow(android.graphics.Canvas c, android.graphics.Path path,
                android.graphics.Paint p) {
            float width = p.getStrokeWidth();
            int alpha = p.getAlpha();
            float d = getResources().getDisplayMetrics().density;
            for (int i = 7; i > 0; i--) {
                p.setStrokeWidth(width + i * 8f * d);
                p.setAlpha(Math.round(alpha * .19f * (8 - i) / 7f));
                c.drawPath(path, p);
            }
            p.setAlpha(alpha);
            p.setStrokeWidth(width);
            c.drawPath(path, p);
        }

        @Override protected void onDraw(Canvas c) {
            float p = animation.getAnimatedFraction();
            if (mode == 2) {
                float length = measure.getLength();
                float end = (p * 2 % 1f) * length;
                float start = end - length * .28f;
                trail.rewind();
                if (start < 0) measure.getSegment(length + start, length, trail, true);
                measure.getSegment(Math.max(0, start), end, trail, true);
                paint.setAlpha((int) (255 * Math.min(1, (1 - p) * 8)));
                glow(c, trail, paint);
            } else {
                double wave = Math.sin(Math.PI * p * (mode == 1 ? 3 : 1));
                paint.setAlpha((int) (255 * wave * wave));
                glow(c, outline, paint);
            }
        }
    }
}
