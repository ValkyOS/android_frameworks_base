// SPDX-License-Identifier: Apache-2.0
package com.android.systemui.statusbar.notification.row;

import android.app.Notification;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityManager;
import android.widget.TextView;

import com.android.systemui.statusbar.notification.collection.EntryAdapter;
import com.android.systemui.statusbar.notification.collection.NotificationEntry;

/** Presentation of a system-pinned heads-up. Never creates a separate window or starts an intent. */
public final class AtelierAlert {
    private static final String KEY = "valky_atelier_alert";
    private static int read(Context c, String suffix, int fallback) {
        return Settings.Secure.getIntForUser(c.getContentResolver(), KEY + suffix,
                fallback, UserHandle.USER_CURRENT);
    }

    static boolean ordinary(Notification n) {
        return n != null && n.fullScreenIntent == null && !Notification.CATEGORY_CALL.equals(n.category)
                && !Notification.CATEGORY_ALARM.equals(n.category)
                && !Notification.CATEGORY_CAR_EMERGENCY.equals(n.category)
                && !Notification.CATEGORY_SYSTEM.equals(n.category)
                && !Notification.CATEGORY_TRANSPORT.equals(n.category)
                && !n.isStyle(Notification.CallStyle.class);
    }

    public static boolean ordinary(NotificationEntry entry) {
        return entry != null && entry.getSbn() != null && ordinary(entry.getSbn().getNotification());
    }

    public static int timeout(Context c, NotificationEntry entry, int fallback) {
        if (!ordinary(entry)) return fallback;
        int seconds = read(c, "_time", 0);
        return seconds >= 2 && seconds <= 10 ? seconds * 1000 : fallback;
    }

    static AtelierAlert create(Context c, EntryAdapter entry, String name) {
        int style = read(c, "", 0);
        if (style < 1 || style > 2 || entry == null || entry.getSbn() == null
                || !ordinary(entry.getSbn().getNotification()) || TextUtils.isEmpty(name)
                || c.getResources().getConfiguration().fontScale > 1.35f
                || c.getSystemService(AccessibilityManager.class).isTouchExplorationEnabled()) {
            return null;
        }
        var icon = entry.getIcons().getStatusBarIcon();
        if (icon == null || icon.getDrawable() == null) return null;
        Drawable.ConstantState state = icon.getDrawable().getConstantState();
        if (state == null) return null;
        return new AtelierAlert(c, style, state.newDrawable(c.getResources()).mutate(), name);
    }

    private final float d;
    private final float sp;
    private final int color;
    private final int background;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable icon;
    private final String label;
    private final String time;
    private final boolean island;
    private final Typeface bold = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private AtelierAlert(Context c, int style, Drawable drawable, String name) {
        d = c.getResources().getDisplayMetrics().density;
        sp = d * c.getResources().getConfiguration().fontScale;
        color = read(c, "_color", 0xffadcaff) | Color.BLACK;
        background = Color.argb(Math.max(55, Math.min(100, read(c, "_opacity", 95))) * 255 / 100,
                12, 12, 18);
        island = style == 2;
        label = name.replace('\n', ' ');
        time = android.text.format.DateFormat.getTimeFormat(c).format(new java.util.Date());
        icon = drawable;
        icon.setTint(Color.luminance(color) > .28f ? 0xff13131a : Color.WHITE);
    }

    boolean aroundCamera(ExpandableNotificationRow row) {
        if (!island || row.getResources().getConfiguration().orientation
                != Configuration.ORIENTATION_PORTRAIT) return false;
        var insets = row.getRootWindowInsets();
        if (insets == null || insets.getDisplayCutout() == null) return false;
        var cutout = insets.getDisplayCutout().getBoundingRectTop();
        return !cutout.isEmpty() && cutout.width() < 52 * d
                && Math.abs(row.getRootView().getWidth() / 2 - cutout.centerX()) < 8 * d;
    }

    int height(ExpandableNotificationRow row) {
        return Math.round(aroundCamera(row) ? 48 * d : Math.max(60 * d, 52 * sp));
    }

    int margin(ExpandableNotificationRow row) {
        return aroundCamera(row) ? Math.max(0, (row.getWidth() - Math.round(230 * d)) / 2)
                : Math.round(6 * d);
    }

    void draw(Canvas canvas, ExpandableNotificationRow row, NotificationContentView content) {
        boolean lens = aroundCamera(row);
        float left = margin(row) + d;
        float right = row.getWidth() - left;
        float h = height(row);
        float mid = h / 2;
        float cy = mid;
        float top = d;
        if (lens) {
            var hole = row.getRootWindowInsets().getDisplayCutout().getBoundingRectTop();
            cy = Math.max(18 * d, Math.min(26 * d, hole.centerY()));
            top = Math.max(d, cy - 18 * d);
            h = cy + 18 * d + d;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(background);
        canvas.drawRoundRect(left, top, right, h - d, mid, mid, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(d);
        paint.setColor(color);
        canvas.drawRoundRect(left, top, right, h - d, mid, mid, paint);
        paint.setStyle(Paint.Style.FILL);
        float radius = (lens ? 12 : 18) * d;
        float cx = left + radius + (lens ? 7 : 11) * d;
        canvas.drawCircle(cx, cy, radius, paint);
        int r = Math.round(radius * .62f);
        icon.setBounds((int) cx - r, (int) cy - r, (int) cx + r, (int) cy + r);
        icon.draw(canvas);
        float x = cx + radius + 7 * d;
        paint.setTypeface(Typeface.DEFAULT);
        paint.setColor(0xffdedeea);
        paint.setTextSize(11 * sp);
        float timeX = right - 15 * d - paint.measureText(time);
        canvas.drawText(time, timeX, cy + 4 * sp, paint);
        float end = lens ? row.getWidth() / 2f - 24 * d : timeX - 8 * d;
        // Reuse only text from the native presentation. Never read private extras.
        TextView title = lens || content.getHeadsUpChild() == null ? null
                : content.getHeadsUpChild().findViewById(com.android.internal.R.id.title)
                    instanceof TextView tv ? tv : null;
        boolean second = title != null && title.isShown() && !TextUtils.isEmpty(title.getText());
        paint.setTypeface(bold);
        paint.setTextSize((lens ? 12 : 14) * sp);
        paint.setColor(Color.WHITE);
        line(canvas, label, x, end, cy + (second ? -3 : 4) * sp);
        if (second) {
            paint.setTypeface(Typeface.DEFAULT);
            paint.setTextSize(12 * sp);
            paint.setColor(0xffdedeea);
            line(canvas, title.getText().toString().replace('\n', ' '), x, end, cy + 14 * sp);
        }
    }

    private void line(Canvas c, String text, float x, float end, float y) {
        if (end > x) c.drawText(TextUtils.ellipsize(text, paint, end - x,
                TextUtils.TruncateAt.END).toString(), x, y, paint);
    }
}
