package com.safebrowser;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** Page screenshot with a movable, resizable selection box (corners resize, inside moves, outside draws anew). */
class CropView extends View {
    final Bitmap src;
    final RectF img = new RectF(), sel = new RectF();
    final Paint shade = new Paint(), edge = new Paint(), knob = new Paint();
    final float dp;
    int drag; // 0-3 corner, 4 move, 5 new box
    float lastX, lastY, startX, startY;

    CropView(Context c, Bitmap src) {
        super(c);
        this.src = src;
        dp = getResources().getDisplayMetrics().density;
        shade.setColor(0x99000000);
        edge.setColor(Color.WHITE);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeWidth(2 * dp);
        knob.setColor(Color.WHITE);
        knob.setAntiAlias(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float s = Math.min((float) w / src.getWidth(), (float) h / src.getHeight());
        float bw = src.getWidth() * s, bh = src.getHeight() * s;
        img.set((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2);
        sel.set(img);
        sel.inset(img.width() * 0.2f, img.height() * 0.25f);
    }

    private float[][] corners() {
        return new float[][]{{sel.left, sel.top}, {sel.right, sel.top}, {sel.left, sel.bottom}, {sel.right, sel.bottom}};
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawBitmap(src, null, img, null);
        c.drawRect(img.left, img.top, img.right, sel.top, shade);
        c.drawRect(img.left, sel.bottom, img.right, img.bottom, shade);
        c.drawRect(img.left, sel.top, sel.left, sel.bottom, shade);
        c.drawRect(sel.right, sel.top, img.right, sel.bottom, shade);
        c.drawRect(sel, edge);
        for (float[] p : corners()) c.drawCircle(p[0], p[1], 8 * dp, knob);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = clamp(e.getX(), img.left, img.right), y = clamp(e.getY(), img.top, img.bottom);
        float min = 32 * dp;
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            drag = 5;
            float[][] cs = corners();
            for (int i = 0; i < 4; i++) {
                if (Math.hypot(cs[i][0] - x, cs[i][1] - y) < 32 * dp) {
                    drag = i;
                    break;
                }
            }
            if (drag == 5 && sel.contains(x, y)) drag = 4;
            startX = lastX = x;
            startY = lastY = y;
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
            if (drag == 4) {
                sel.offset(clamp(x - lastX, img.left - sel.left, img.right - sel.right),
                        clamp(y - lastY, img.top - sel.top, img.bottom - sel.bottom));
            } else if (drag == 5) {
                if (Math.abs(x - startX) > min && Math.abs(y - startY) > min)
                    sel.set(Math.min(startX, x), Math.min(startY, y), Math.max(startX, x), Math.max(startY, y));
            } else {
                if (drag == 0 || drag == 2) sel.left = Math.min(x, sel.right - min);
                else sel.right = Math.max(x, sel.left + min);
                if (drag == 0 || drag == 1) sel.top = Math.min(y, sel.bottom - min);
                else sel.bottom = Math.max(y, sel.top + min);
            }
            lastX = x;
            lastY = y;
            invalidate();
        }
        return true;
    }

    Bitmap crop() {
        float s = src.getWidth() / img.width();
        int l = Math.max(0, Math.round((sel.left - img.left) * s)), t = Math.max(0, Math.round((sel.top - img.top) * s));
        int w = Math.max(1, Math.min(src.getWidth() - l, Math.round(sel.width() * s)));
        int h = Math.max(1, Math.min(src.getHeight() - t, Math.round(sel.height() * s)));
        return Bitmap.createBitmap(src, l, t, w, h);
    }
}
