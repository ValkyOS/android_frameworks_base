// SPDX-License-Identifier: Apache-2.0
package com.android.systemui.volume.dialog;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.AttributeSet;
import android.view.View;

/** Replace only the painted backing. Leave the ringer binder's blur layers and hit targets intact. */
public final class AtelierVolumeSurface extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int style, opacity, accent;
    private float radius;

    public AtelierVolumeSurface(Context context, AttributeSet attrs) {
        super(context, attrs);
        setWillNotDraw(false);
    }

    private int read(String suffix, int fallback) {
        return Settings.Secure.getIntForUser(getContext().getContentResolver(),
                "valky_atelier_volume" + suffix, fallback, UserHandle.USER_CURRENT);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        style = read("", 0);
        float density = getResources().getDisplayMetrics().density;
        opacity = Math.max(40, Math.min(100, read("_opacity", style == 2 ? 65 : 95)));
        accent = read("_color", 0xffadcaff) | Color.BLACK;
        radius = Math.max(0, Math.min(36, read("_radius", style == 1 ? 12 : 30))) * density;
        paint.setStrokeWidth(density * (style == 3 ? 2f : 1f));
    }

    @Override public void draw(Canvas canvas) {
        if (style < 1 || style > 3) {
            super.draw(canvas);
            return;
        }
        float inset = paint.getStrokeWidth() / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(style == 1 ? 0xff101219 : style == 2 ? 0xff34445d
                : android.graphics.Color.rgb(Color.red(accent) / 4,
                        Color.green(accent) / 4, Color.blue(accent) / 4));
        paint.setAlpha(255 * opacity / 100);
        canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                radius, radius, paint);
        if (style != 1) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(style == 2 ? 0x80ffffff : accent);
            canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                    radius, radius, paint);
        }
    }
}
