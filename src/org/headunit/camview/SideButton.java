package org.headunit.camview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** Tall rounded tonal button with a line icon and a label, in the Android Auto / Material 3 dark style. */
final class SideButton extends View {
    enum Icon { CLOSE, KEEP, WIDE, SETTINGS }
    enum Tone { NEUTRAL, DANGER }

    private final Icon icon;
    private final Tone tone;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private String label;
    private boolean active;
    private boolean pressed;

    SideButton(Context c, Icon icon, Tone tone, String label, final Runnable action) {
        super(c);
        this.icon = icon;
        this.tone = tone;
        this.label = label;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { action.run(); } });
    }

    void setLabel(String s) { if (!s.equals(label)) { label = s; invalidate(); } }

    /** Toggle buttons show a highlighted (primary tonal) fill while on. */
    void setActive(boolean on) { if (on != active) { active = on; invalidate(); } }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: pressed = true; invalidate(); break;
            case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: pressed = false; invalidate(); break;
            default: break;
        }
        return super.onTouchEvent(e);
    }

    @Override protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        int bg, fg;
        if (tone == Tone.DANGER) { bg = pressed ? 0xFFA3302A : 0xFF8C1D18; fg = 0xFFF9DEDC; }
        else if (active) { bg = pressed ? 0xFF9BB8E8 : 0xFFA8C7FA; fg = 0xFF062E6F; }
        else { bg = pressed ? 0xFF3C4049 : 0xFF2B2E35; fg = 0xFFE3E3E8; }

        fill.setColor(bg);
        rect.set(0, 0, w, h);
        float radius = w * 0.28f;
        cv.drawRoundRect(rect, radius, radius, fill);

        float iconSize = w * 0.36f, cx = w / 2, cy = h / 2 - w * 0.08f;
        stroke.setColor(fg);
        stroke.setStrokeWidth(w * 0.055f);
        fill.setColor(fg);
        drawIcon(cv, cx, cy, iconSize / 2);

        text.setColor(fg);
        text.setTextSize(w * 0.19f);
        float y = cy + iconSize / 2 + w * 0.26f;
        for (String line : label.split("\n")) { cv.drawText(line, cx, y, text); y += w * 0.23f; }
    }

    private void drawIcon(Canvas cv, float cx, float cy, float r) {
        switch (icon) {
            case CLOSE:
                cv.drawLine(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f, stroke);
                cv.drawLine(cx + r * 0.7f, cy - r * 0.7f, cx - r * 0.7f, cy + r * 0.7f, stroke);
                break;
            case KEEP: {   // padlock
                RectF body = new RectF(cx - r * 0.75f, cy - r * 0.05f, cx + r * 0.75f, cy + r * 0.85f);
                cv.drawRoundRect(body, r * 0.2f, r * 0.2f, fill);
                RectF arc = new RectF(cx - r * 0.5f, cy - r * 0.95f, cx + r * 0.5f, cy + r * 0.45f);
                Path p = new Path();
                p.arcTo(arc, 180, 180);
                p.lineTo(cx + r * 0.5f, cy + r * 0.05f);
                cv.drawPath(p, stroke);
                cv.drawLine(cx - r * 0.5f, cy - r * 0.25f, cx - r * 0.5f, cy + r * 0.05f, stroke);
                break;
            }
            case WIDE: {   // frame with arrows pointing out to both sides
                RectF f = new RectF(cx - r * 0.95f, cy - r * 0.55f, cx + r * 0.95f, cy + r * 0.55f);
                cv.drawRoundRect(f, r * 0.25f, r * 0.25f, stroke);
                cv.drawLine(cx - r * 0.55f, cy, cx + r * 0.55f, cy, stroke);
                Path l = new Path();
                l.moveTo(cx - r * 0.3f, cy - r * 0.25f); l.lineTo(cx - r * 0.55f, cy); l.lineTo(cx - r * 0.3f, cy + r * 0.25f);
                cv.drawPath(l, stroke);
                Path rr = new Path();
                rr.moveTo(cx + r * 0.3f, cy - r * 0.25f); rr.lineTo(cx + r * 0.55f, cy); rr.lineTo(cx + r * 0.3f, cy + r * 0.25f);
                cv.drawPath(rr, stroke);
                break;
            }
            case SETTINGS: {   // gear
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    cv.drawLine(cx + (float) Math.cos(a) * r * 0.62f, cy + (float) Math.sin(a) * r * 0.62f,
                                cx + (float) Math.cos(a) * r * 0.95f, cy + (float) Math.sin(a) * r * 0.95f, stroke);
                }
                cv.drawCircle(cx, cy, r * 0.58f, stroke);
                cv.drawCircle(cx, cy, r * 0.22f, stroke);
                break;
            }
        }
    }
}
