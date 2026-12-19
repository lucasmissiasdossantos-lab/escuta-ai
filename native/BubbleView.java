package com.escutaai.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** A bolinha flutuante: círculo rosa-roxo com barras de som e ondas quando está ouvindo. */
public class BubbleView extends View {
    private final Paint circle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;
    private boolean listening = false;
    private float phase = 0f;
    private ValueAnimator anim;

    public BubbleView(Context ctx) {
        super(ctx);
        d = ctx.getResources().getDisplayMetrics().density;
        bar.setColor(0xFFFFFFFF);
        ring.setStyle(Paint.Style.FILL);
    }

    /** Raio do círculo principal. */
    float radius() { return 28 * d; }

    public void setListening(boolean on) {
        listening = on;
        if (anim != null) { anim.cancel(); anim = null; }
        if (on) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1400);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        } else {
            phase = 0f;
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, rad = radius();
        float maxR = Math.min(cx, cy);

        // ondas na água
        if (listening) {
            for (int i = 0; i < 3; i++) {
                float p = (phase + i / 3f) % 1f;
                float rr = rad + (maxR - rad) * p;
                ring.setColor(0xFFFF3D7F);
                ring.setAlpha((int) (110 * (1 - p)));
                c.drawCircle(cx, cy, rr, ring);
            }
        } else {
            ring.setColor(0x55000000);
            c.drawCircle(cx, cy + 2 * d, rad + 2 * d, ring);
        }

        circle.setShader(new LinearGradient(cx - rad, cy - rad, cx + rad, cy + rad,
                0xFFFF3D7F, 0xFFA12BFF, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, rad, circle);

        // barras de som
        float[] base = {0.30f, 0.55f, 0.75f, 0.50f, 0.28f};
        float bw = 4.2f * d, gap = 3.2f * d;
        float total = 5 * bw + 4 * gap;
        float x0 = cx - total / 2f;
        for (int i = 0; i < 5; i++) {
            float h = base[i];
            if (listening) {
                double w = Math.sin((phase * 2 * Math.PI * 2) + i * 1.3);
                h = 0.25f + 0.55f * (float) ((w + 1) / 2);
            }
            float bh = rad * 1.25f * h;
            float x = x0 + i * (bw + gap);
            r.set(x, cy - bh / 2f, x + bw, cy + bh / 2f);
            c.drawRoundRect(r, bw / 2f, bw / 2f, bar);
        }
    }
}
