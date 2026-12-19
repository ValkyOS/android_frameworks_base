/* SPDX-License-Identifier: Apache-2.0 */
package com.android.systemui.battery;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/** Normalized motion artwork shared by the Atelier sample and the two SystemUI effects. */
public final class AtelierMotion {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();
    private int color;
    private float envelope;

    private void stroke(float width, float opacity) {
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(width);
        ink.setColor(color);
        ink.setAlpha(Math.round(255 * envelope * opacity));
    }

    public void draw(Canvas canvas, boolean fingerprint, int style, int tint, float progress,
            float x, float y, float size, float rotation) {
        if (style < 0 || style > 3 || size <= 0) return;
        int save = canvas.save();
        canvas.translate(x, y);
        canvas.rotate(rotation);
        canvas.scale(size / 100f, size / 100f);
        float t = Math.max(0, Math.min(1, progress));
        color = tint | Color.BLACK;
        envelope = Math.min(1, t * 9) * Math.min(1, (1 - t) * 3);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        if (style == 0) {
            // Approximate the system ripple only in the preview.
            stroke(13, .18f);
            canvas.drawCircle(0, 0, 94 * t, ink);
            stroke(2, .8f);
            canvas.drawCircle(0, 0, 94 * t, ink);
        } else if (fingerprint) {
            float r = 20 + 64 * t;
            if (style == 1) {
                for (int i = 0; i < 6; i++) {
                    float a = r * (.36f + i * .12f);
                    rect.set(-a, -a * 1.15f, a, a * 1.15f);
                    stroke(1.8f, .95f - i * .09f);
                    canvas.drawArc(rect, -80 + i * 32 + t * 115, 292, false, ink);
                }
            } else if (style == 2) {
                for (int i = 0; i < 9; i++) {
                    canvas.rotate(40);
                    float bend = r * (.5f + .25f * (float) Math.sin(7 * t + i));
                    path.rewind();
                    path.moveTo(0, -12);
                    path.cubicTo(bend, -r, -bend, -r, 0, -r * 1.12f);
                    stroke(5, .12f);
                    canvas.drawPath(path, ink);
                    stroke(1.2f, .92f);
                    canvas.drawPath(path, ink);
                }
            } else {
                canvas.rotate(70 * t);
                for (int i = 0; i < 12; i++) {
                    canvas.rotate(30);
                    path.rewind();
                    path.moveTo(-r * .18f, -r * .7f);
                    path.lineTo(0, -r);
                    path.lineTo(r * .18f, -r * .7f);
                    path.lineTo(0, -r * .42f);
                    path.close();
                    stroke(1, i % 2 == 0 ? .95f : .45f);
                    canvas.drawPath(path, ink);
                    ink.setStyle(Paint.Style.FILL);
                    ink.setAlpha(Math.round(55 * envelope));
                    canvas.drawPath(path, ink);
                }
            }
        } else if (style == 1) {
            for (int i = 0; i < 6; i++) {
                stroke(14 - i * 2, .06f + .045f * i);
                canvas.drawCircle(0, 0, 85 * t + i, ink);
            }
            for (int i = -4; i <= 4; i++) {
                float h = (t * 120 + Math.abs(i * 23)) % 110;
                stroke(1.5f, .86f);
                canvas.drawLine(i * (4 + h * .1f), -h, i * (4 + h * .1f), -h - 6, ink);
            }
        } else if (style == 2) {
            canvas.translate(0, -38 - t * 24);
            stroke(2.4f, .96f);
            canvas.drawRoundRect(-15, -24, 15, 24, 5, 5, ink);
            canvas.drawLine(-5, -28, 5, -28, ink);
            float top = 20 - 39 * t;
            path.rewind();
            path.moveTo(-11, top);
            path.cubicTo(-4, top - 6, 5, top + 6, 11, top);
            path.lineTo(11, 20);
            path.lineTo(-11, 20);
            path.close();
            ink.setStyle(Paint.Style.FILL);
            canvas.drawPath(path, ink);
        } else {
            for (int i = -3; i <= 3; i++) {
                float bend = 35 * (float) Math.sin(6 * t + .34f * i);
                path.rewind();
                path.moveTo(i * 2, 0);
                path.cubicTo(bend * 2, -40, -bend * 2, -62, i * 8, -112 * t);
                stroke(2.1f, 1 - .2f * Math.abs(i));
                canvas.drawPath(path, ink);
            }
        }
        canvas.restoreToCount(save);
    }
}
