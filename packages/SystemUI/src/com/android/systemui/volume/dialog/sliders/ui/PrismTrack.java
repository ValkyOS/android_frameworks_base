// SPDX-License-Identifier: Apache-2.0
package com.android.systemui.volume.dialog.sliders.ui;

import android.graphics.*;

/** Prism Pillars. Coordinates follow the Atelier artwork, scaled to the native track. */
public final class PrismTrack {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private static final int INK = 0xff161619, DIM = 0x40ffffff, WHITE = Color.WHITE;
    private final String[] labels = new String[101];

    private void bar(Canvas c, float x, float y, float w, float h, int color) {
        p.setColor(color);
        float r = Math.min(w,h)/2;
        c.drawRoundRect(x-w/2,y-h/2,x+w/2,y+h/2,r,r,p);
    }

    public static int iconColor(int kind, float v, boolean vertical) {
        return vertical && (kind == 1 || kind == 4 || kind == 7) && v > .22f ? INK : WHITE;
    }

    public void drawBrightness(Canvas c, float w, float h, int kind, float progress,
            int accent, boolean percent, boolean rtl) {
        if (w <= 0 || h <= 0) return;
        draw(c, w, h, kind, progress, accent, percent, false, rtl);
        float scale = Math.min(h / 52f, w / 120f);
        int save = c.save();
        c.translate(rtl ? w - 17 * scale : 17 * scale, h / 2f);
        c.scale(scale, scale);
        p.setColor(WHITE);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(0, 0, 4.5f, p);
        for (int ray = 0; ray < 8; ray++) {
            c.drawRoundRect(-.9f, -10, .9f, -6.8f, .9f, .9f, p);
            c.rotate(45);
        }
        c.restoreToCount(save);
    }

    public void draw(Canvas c, float w, float h, int kind, float progress, int accent,
            boolean percent, boolean vertical, boolean rtl) {
        if (w <= 0 || h <= 0) return;
        float v = Math.min(1,Math.max(0,progress));
        float unit = vertical ? Math.min(w/66,h/130) : Math.min(h/52,w/120);
        float width = w/unit, height = h/unit;
        c.save();
        c.scale(unit,unit);
        float r = Math.min(width,height)/2.6f;
        path.reset();
        path.addRoundRect(0,0,width,height,r,r,Path.Direction.CW);
        c.clipPath(path);
        p.setColor(0xff292c36);
        c.drawPaint(p);
        if (vertical) {
            pillar(c,width,height,kind,v,accent);
        } else {
            c.save();
            if (rtl) { c.translate(width,0); c.scale(-1,1); }
            c.translate(33,height/2);
            strip(c,width-(percent ? 80 : 45),kind,v,accent);
            c.restore();
        }
        if (percent) {
            int i = Math.round(v*100);
            if (labels[i] == null) labels[i] = i+"%";
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(vertical ? 14 : 12);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setColor(vertical && v>.8f ? iconColor(kind,v,true) : WHITE);
            c.drawText(labels[i],vertical ? width/2 : rtl ? 24 : width-24,
                    vertical ? 22 : height/2+4,p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.6f);
        p.setColor(0x38ffffff);
        c.drawRoundRect(0,0,width,height,r,r,p);
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    private void pillar(Canvas c,float w,float h,int kind,float v,int accent) {
        float mid=w/2, span=h-68, y=h*(1-v);
        if (kind==1 || kind==4 || kind==7) {
            p.setColor(0xfff5f5fb);
            c.drawRect(0,y,w,h,p);
            if (kind==7 && v>.04f && v<.96f) {
                path.reset();
                path.moveTo(0,y+1);
                path.cubicTo(w*.24f,y-18,w*.65f,y+5,w,y-7);
                path.lineTo(w,y+1);
                c.drawPath(path,p);
            }
            if (kind==1 && v>0) bar(c,mid,Math.min(y+7,h-36),30,4.5f,
                    v>.16f ? INK : WHITE);
        } else if (kind==3) {
            for (int i=0;i<=100;i+=4) {
                float d=(100*v-i)*1.5f;
                if (Math.abs(d)>span/2) continue;
                int alpha=(int)(255*Math.max(.1f,1-4*d*d/(span*span)));
                bar(c,mid,h/2+d,i%20==0 ? 34 : 18,2,Color.argb(alpha,255,255,255));
            }
            bar(c,mid,h/2,44,5,accent);
        } else if (kind==6) {
            int n=Math.max(5,Math.round(span/15));
            for (int i=0;i<n;i++) {
                float f=(float)i/(n-1);
                boolean current=i==Math.round(v*(n-1));
                p.setColor(current || f<=v ? WHITE : DIM);
                c.drawCircle(mid,h-34-f*span,current ? 9 : f<=v ? 4.25f : 2.75f,p);
            }
        } else {
            int rows=Math.max(6,Math.round(span/(kind==8 ? 12 : 11)));
            for (int i=0;i<rows;i++) {
                float f=(i+.5f)/rows, at=h-34-span*f;
                if (kind==8) {
                    p.setColor(f<=v ? WHITE : DIM);
                    for (int j=-1;j<=1;j++) c.drawCircle(mid+j*13,at,3,p);
                } else if (kind==5) {
                    bar(c,mid,at,24+18*f,6,f<=v ? WHITE : DIM);
                } else {
                    bar(c,mid,at,(rows-1-i)%3==0 ? 36 : 20,2.5f,f<=v ? accent : DIM);
                }
            }
        }
    }

    private void strip(Canvas c,float w,int kind,float v,int accent) {
        float x=w*v;
        if (kind==1 || kind==4) {
            float h=kind==1 ? 5 : 26;
            bar(c,w/2,0,w,h,DIM);
            float k=(w-26)*v+13;
            bar(c,(k+13)/2,0,k+13,h,WHITE);
            if (kind==1) bar(c,k,0,26,20,WHITE);
            else bar(c,k,0,3,13,INK);
        } else if (kind==7) {
            bar(c,(x+w)/2,0,w-x,3,DIM);
            p.setColor(WHITE);
            p.setStrokeWidth(3);
            for (int i=0;i<x;i+=2) {
                float j=Math.min(x,i+2);
                c.drawLine(i,6*(float)Math.sin(i/6f),j,6*(float)Math.sin(j/6f),p);
            }
            bar(c,x,0,5,24,accent);
        } else if (kind==3) {
            for (int i=0;i<=100;i+=4) {
                float pos=w/2+(i-v*100)*2;
                if (pos>=0 && pos<=w) bar(c,pos,0,2,i%20==0 ? 24 : 12,WHITE);
            }
            bar(c,w/2,0,5,30,accent);
        } else {
            int n=Math.max(3,Math.min(kind==6 ? 11 : kind==5 ? 18 : kind==8 ? 20 : 31,
                    (int)(w/(kind==6 ? 13 : kind==2 ? 4 : 7))));
            for (int i=0;i<n;i++) {
                float f=(i+.5f)/n, pos=w*f;
                int color=f<=v ? WHITE : DIM;
                p.setColor(color);
                if (kind==8) {
                    for (int j=-1;j<=1;j++) c.drawCircle(pos,j*8,2.5f,p);
                } else if (kind==6) {
                    boolean current=i==Math.round(v*(n-1));
                    if (current) p.setColor(WHITE);
                    c.drawCircle(pos,0,current ? 8 : f<=v ? 4 : 2.5f,p);
                } else if (kind==5) {
                    float h=9+17*f;
                    bar(c,pos,13-h/2,w/n-2,h,color);
                } else bar(c,pos,0,2,i%5==0 ? 20 : 10,color);
            }
            if (kind==2) bar(c,x,0,5,26,accent);
        }
    }
}
