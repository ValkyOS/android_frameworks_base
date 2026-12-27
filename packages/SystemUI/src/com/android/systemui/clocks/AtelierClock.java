// SPDX-License-Identifier: Apache-2.0
package com.android.systemui.clocks;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.format.DateFormat;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextClock;

import java.util.Calendar;
import java.util.Locale;

/** Same renderer in Settings and SystemUI. TextClock owns time, timezone and visibility. */
public final class AtelierClock extends TextClock {
    public static final String COLORS = "valky_atelier_clock_parts";
    public static final String ALIGN = "va136_clock_align";
    public static final String DATE_PLACE = "va136_clock_date";
    public float previewScale;
    private int alignment, datePlace;

    public static int wallColor(Context context) {
        try {
            android.app.WallpaperManager wm = context.getSystemService(android.app.WallpaperManager.class);
            android.app.WallpaperColors c = wm.getWallpaperColors(android.app.WallpaperManager.FLAG_LOCK);
            if (c == null) c = wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM);
            if (c != null) {
                float[] hsv = new float[3];
                android.graphics.Color.colorToHSV(c.getPrimaryColor().toArgb(), hsv);
                boolean light = (c.getColorHints() & android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0;
                hsv[1] = Math.min(hsv[1], light ? .9f : .32f);
                hsv[2] = light ? .29f : 1f;
                return android.graphics.Color.HSVToColor(hsv);
            }
        } catch (RuntimeException unavailable) {
            // A locked profile may not expose its wallpaper.
        }
        return 0xffffffff;
    }

    // Always called on a fresh layout. Preserve dual labels and integral dial markings.
    public static void arrange(View v, int align, int place, int style) {
        if (v instanceof AtelierClock face) {
            face.alignment = align;
            face.datePlace = place;
            face.invalidate();
        } else if (v instanceof android.widget.LinearLayout group) {
            if (place != 0 && style != 70) {
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (String.valueOf(child.getTag()).startsWith("date")) {
                        group.removeViewAt(i);
                        group.addView(child, place == 1 ? 0 : group.getChildCount());
                        break;
                    }
                }
            }
            group.setGravity(android.view.Gravity.TOP | (align < 0 ? android.view.Gravity.LEFT
                    : align > 0 ? android.view.Gravity.RIGHT : android.view.Gravity.CENTER_HORIZONTAL));
        }
    }

    public static void fitText(View v, float zoom, int align) {
        if (!(v instanceof android.widget.LinearLayout group) || group.getWidth() == 0) return;
        float margin = 10 * v.getResources().getDisplayMetrics().density;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            float slack = Math.max(0, (group.getWidth() - child.getWidth() * zoom - 2 * margin) / 2);
            float center = group.getWidth() / 2f + align * slack / Math.max(.5f, zoom);
            child.setTranslationX(center - child.getLeft() - child.getWidth() / 2f);
        }
    }

    private static final int LIGHT = 0xfffaf7ff;
    private static final int ICE = 0xffadcaff;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Calendar now = Calendar.getInstance();
    private int hour = LIGHT, minute = ICE, date = LIGHT;
    private static final Typeface LABEL = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface HEAVY = Typeface.create("sans-serif-black", Typeface.NORMAL);

    public AtelierClock(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    // A zero component inherits the base tint. Only opaque custom colors are accepted.
    public static int[] decode(String encoded) {
        int[] colors = new int[3];
        if (encoded != null && encoded.length() <= 36) {
            String[] parts = encoded.split(",", -1);
            if (parts.length == 3) {
                for (int i = 0; i < 3; i++) {
                    try {
                        int value = Integer.parseInt(parts[i]);
                        if ((value >>> 24) == 255) colors[i] = value;
                    } catch (NumberFormatException ignored) {
                        // Keep the inherited tint.
                    }
                }
            }
        }
        return colors;
    }

    public static void applyParts(View root, String encoded, int tint, boolean dozing) {
        paintParts(root, decode(encoded), tint, dozing);
    }

    private static int color(int value, int tint, int original, boolean dozing) {
        if (dozing) return 0xffffffff;
        return value != 0 ? value : (tint != 0 ? tint : original);
    }

    private static void paintParts(View v, int[] colors, int tint, boolean dozing) {
        if (v instanceof AtelierClock face) {
            face.hour = color(colors[0], tint, LIGHT, dozing);
            face.minute = color(colors[1], tint, ICE, dozing);
            face.date = color(colors[2], tint, LIGHT, dozing);
            face.invalidate();
        } else if (v instanceof TextClock text && v.getTag() instanceof String tag) {
            int role = tag.startsWith("hour") ? 0 : tag.startsWith("minute") ? 1 : 2;
            text.setTextColor(color(colors[role], tint, tag.endsWith("_ice") ? ICE : LIGHT, dozing));
        } else if (v instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                paintParts(group.getChildAt(i), colors, tint, dozing);
            }
        }
    }

    // Leave a small horizontal inset even at maximum zoom on narrow phones.
    public float fitZoom(float requested) {
        boolean dial = "swiss".equals(getTag()) || "chrono".equals(getTag());
        float designWidth = (dial ? 200f : 268f) * getResources().getDisplayMetrics().density;
        return getMeasuredWidth() > 0
                ? Math.min(requested, getMeasuredWidth() * .98f / designWidth) : requested;
    }

    @Override
    protected void onDraw(Canvas c) {
        // Keep TextClock's formatted text for accessibility, draw the face instead.
        now.setTimeZone(java.util.TimeZone.getDefault());
        now.setTimeInMillis(System.currentTimeMillis());
        int h = now.get(Calendar.HOUR_OF_DAY);
        int m = now.get(Calendar.MINUTE);
        boolean swiss = "swiss".equals(getTag());
        boolean dial = swiss || "chrono".equals(getTag());
        float w = dial ? 200 : 268;
        float height = dial ? 200 : 122;
        float scale = Math.min(getWidth() / w, getHeight() / height);
        c.save();
        float room = Math.max(0, getWidth() / Math.max(1f, previewScale > 0 ? previewScale : getScaleX()) - w * scale);
        c.translate(getWidth() / 2f + alignment * room * .44f, getHeight() / 2f);
        c.scale(scale, scale);
        if (dial) {
            dial(c, h, m, swiss);
        } else {
            if (!DateFormat.is24HourFormat(getContext())) h = (h + 11) % 12 + 1;
            boolean dots = "dots".equals(getTag());
            if (datePlace == 1) c.translate(0, 30);
            for (int i = 0; i < 4; i++) {
                int value = i < 2 ? h : m;
                int digit = i % 2 == 0 ? value / 10 : value % 10;
                float x = i * 61 - 100 + (i >= 2 ? 17 : 0);
                int color = i < 2 ? hour : minute;
                if (dots) matrix(c, digit, x, color);
                else block(c, digit, x, color);
            }
            fill(hour);
            c.drawCircle(0, -25, 4, ink);
            fill(minute);
            c.drawCircle(0, -5, 4, ink);
            label(c, DateFormat.format("EEE, d MMM", now).toString(), 0, datePlace == 1 ? -76 : 51, 16, date);
        }
        c.restore();
    }

    private void fill(int color) {
        ink.setStyle(Paint.Style.FILL);
        ink.setColor(color);
    }

    private void label(Canvas c, String s, float x, float y, float size, int color) {
        fill(color);
        ink.setTextAlign(Paint.Align.CENTER);
        ink.setTypeface(LABEL);
        ink.setTextSize(size);
        c.drawText(s, x, y, ink);
    }

    private void dial(Canvas c, int h, int m, boolean swiss) {
        fill(0x88090e1b);
        c.drawCircle(0, 0, 98, ink);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(1);
        ink.setColor(0x66ffffff);
        c.drawCircle(0, 0, 97, ink);
        if (!swiss) {
            ink.setStrokeWidth(3);
            ink.setColor(minute);
            box.set(-70, -70, 70, 70);
            c.drawArc(box, 180, 180, false, ink);
            ink.setColor(0x55ffffff);
            c.drawLine(-69, 0, 69, 0, ink);
        }
        ink.setStrokeCap(Paint.Cap.ROUND);
        c.save();
        for (int i = 0; i < 60; i++) {
            boolean major = i % 5 == 0;
            ink.setColor(major ? hour : 0x99ffffff);
            ink.setStrokeWidth(major ? 3 : 1);
            c.drawLine(0, -91, 0, major ? -79 : -86, ink);
            c.rotate(6);
        }
        c.restore();
        if (swiss) {
            fill(0x33ffffff);
            box.set(34, -11, 64, 11);
            c.drawRoundRect(box, 5, 5, ink);
        } else {
            label(c, "12", 0, -49, 14, hour);
            label(c, "6", 0, 60, 14, hour);
        }
        label(c, String.format(Locale.ROOT, "%02d", now.get(Calendar.DAY_OF_MONTH)),
                swiss ? 49 : 0, swiss ? 5 : 34, 14, date);
        hand(c, (h % 12) * 30 + m * .5f, 45, 6, hour);
        hand(c, m * 6, 73, 4, minute);
        c.drawCircle(0, 0, 5, ink);
        fill(0xff162037);
        c.drawCircle(0, 0, 2, ink);
    }

    private void hand(Canvas c, float degrees, float length, float width, int color) {
        c.save();
        c.rotate(degrees);
        fill(0x99000000);
        ink.setStrokeWidth(width + 2);
        c.drawLine(0, 7, 0, -length, ink);
        fill(color);
        ink.setStrokeWidth(width);
        c.drawLine(0, 7, 0, -length, ink);
        c.restore();
    }

    private static final int[][] GLYPHS = {
        {14,17,19,21,25,17,14}, {4,12,4,4,4,4,14}, {14,17,1,2,4,8,31},
        {30,1,1,14,1,1,30}, {2,6,10,18,31,2,2}, {31,16,16,30,1,1,30},
        {14,16,16,30,17,17,14}, {31,1,2,4,8,8,8}, {14,17,17,14,17,17,14},
        {14,17,17,15,1,1,14}
    };

    private void matrix(Canvas c, int digit, float x, int color) {
        for (int row = 0; row < 7; row++) {
            for (int col = 0; col < 5; col++) {
                fill((GLYPHS[digit][row] & (16 >> col)) != 0 ? color : 0x22ffffff);
                c.drawCircle(x + (col - 2) * 10, row * 11 - 48, 4, ink);
            }
        }
    }

    private void block(Canvas c, int digit, float x, int color) {
        fill(color);
        if (digit == 0) {
            box.set(x - 23, -53, x + 23, 23);
            c.drawRoundRect(box, 23, 23, ink);
            fill(0xff101325);
            box.set(x - 7, -37, x + 7, 7);
            c.drawRoundRect(box, 7, 7, ink);
        } else {
            ink.setTextAlign(Paint.Align.CENTER);
            ink.setTextSize(96);
            ink.setTypeface(HEAVY);
            c.drawText(Integer.toString(digit), x, 19, ink);
        }
        fill(0xff151828);
        c.drawRect(x - 27, -17, x + 27, -14, ink);
    }
}
