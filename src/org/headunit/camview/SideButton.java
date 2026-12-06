package org.headunit.camview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** Tall rounded tonal button with a line icon and a label, in the Android Auto / Material 3 dark style. */
final class SideButton extends View {
    enum Icon { CLOSE, KEEP, FOCUS, WIDE, SETTINGS }
    enum Tone { NEUTRAL, DANGER }

    private Icon icon;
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

    void setIcon(Icon i) { if (i != icon) { icon = i; invalidate(); } }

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

        // Short buttons (settings while "Mantener" is showing) stack the icon and label more tightly.
        boolean compact = h < w * 1.1f;
        float iconSize = compact ? h * 0.36f : w * 0.36f;
        float cx = w / 2, cy = compact ? h * 0.37f : h / 2 - w * 0.08f;
        stroke.setColor(fg);
        fill.setColor(fg);
        drawIcon(cv, cx, cy, iconSize / 2);

        text.setColor(fg);
        text.setTextSize(w * (compact ? 0.16f : 0.19f));
        float y = compact ? h * 0.86f : cy + iconSize / 2 + w * 0.26f;
        for (String line : label.split("\n")) { cv.drawText(line, cx, y, text); y += w * 0.23f; }
    }

    // Material icons (24x24 viewport), filled.
    private static final String CLOSE = "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z";
    private static final String LOCK = "M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10C20,8.9 19.1,8 18,8zM12,17c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2s2,0.9 2,2S13.1,17 12,17zM15.1,8H8.9V6c0,-1.71 1.39,-3.1 3.1,-3.1s3.1,1.39 3.1,3.1V8z";
    private static final String FOCUS = "M5,15H3v4c0,1.1 0.9,2 2,2h4v-2H5V15zM5,5h4V3H5C3.9,3 3,3.9 3,5v4h2V5zM19,3h-4v2h4v4h2V5C21,3.9 20.1,3 19,3zM19,19h-4v2h4c1.1,0 2,-0.9 2,-2v-4h-2V19zM12,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3s3,-1.34 3,-3S13.66,9 12,9z";
    private static final String WIDE = "M7,14H5v5h5v-2H7V14zM5,10h2V7h3V5H5V10zM17,17h-3v2h5v-5h-2V17zM14,5v2h3v3h2V5H14z";
    private static final String GEAR = "M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z";

    private static final java.util.Map<Icon, Path> PATHS = new java.util.EnumMap<>(Icon.class);

    private static Path pathFor(Icon icon) {
        Path p = PATHS.get(icon);
        if (p == null) {
            String d = icon == Icon.CLOSE ? CLOSE : icon == Icon.KEEP ? LOCK : icon == Icon.FOCUS ? FOCUS
                     : icon == Icon.WIDE ? WIDE : GEAR;
            p = parse(d);
            p.setFillType(Path.FillType.EVEN_ODD);
            PATHS.put(icon, p);
        }
        return p;
    }

    private void drawIcon(Canvas cv, float cx, float cy, float r) {
        Path p = new Path(pathFor(icon));
        Matrix m = new Matrix();
        float scale = r * 2 / 24f * 1.5f;
        m.setScale(scale, scale);
        m.postTranslate(cx - 12 * scale, cy - 12 * scale);
        p.transform(m);
        cv.drawPath(p, fill);
    }

    /** Minimal SVG path reader: M L H V C S Z, absolute and relative (all the Material icons above need). */
    private static Path parse(String d) {
        Path path = new Path();
        java.util.regex.Matcher t = java.util.regex.Pattern.compile("[MmLlHhVvCcSsZz]|-?\\d*\\.?\\d+(?:e-?\\d+)?").matcher(d);
        java.util.List<String> tok = new java.util.ArrayList<>();
        while (t.find()) tok.add(t.group());
        float x = 0, y = 0, sx = 0, sy = 0, cx2 = 0, cy2 = 0;   // current point, subpath start, last control point
        char cmd = 'M';
        int i = 0;
        while (i < tok.size()) {
            String s = tok.get(i);
            if (Character.isLetter(s.charAt(0))) { cmd = s.charAt(0); i++; if (cmd == 'z' || cmd == 'Z') { path.close(); x = sx; y = sy; } continue; }
            boolean rel = Character.isLowerCase(cmd);
            switch (Character.toUpperCase(cmd)) {
                case 'M': { float nx = num(tok, i++) + (rel ? x : 0), ny = num(tok, i++) + (rel ? y : 0);
                    path.moveTo(nx, ny); x = sx = nx; y = sy = ny; cmd = rel ? 'l' : 'L'; break; }
                case 'L': { float nx = num(tok, i++) + (rel ? x : 0), ny = num(tok, i++) + (rel ? y : 0);
                    path.lineTo(nx, ny); x = nx; y = ny; break; }
                case 'H': { float nx = num(tok, i++) + (rel ? x : 0); path.lineTo(nx, y); x = nx; break; }
                case 'V': { float ny = num(tok, i++) + (rel ? y : 0); path.lineTo(x, ny); y = ny; break; }
                case 'C': { float a = num(tok, i++) + (rel ? x : 0), b = num(tok, i++) + (rel ? y : 0),
                        c = num(tok, i++) + (rel ? x : 0), e = num(tok, i++) + (rel ? y : 0),
                        nx = num(tok, i++) + (rel ? x : 0), ny = num(tok, i++) + (rel ? y : 0);
                    path.cubicTo(a, b, c, e, nx, ny); cx2 = c; cy2 = e; x = nx; y = ny; break; }
                case 'S': { float c = num(tok, i++) + (rel ? x : 0), e = num(tok, i++) + (rel ? y : 0),
                        nx = num(tok, i++) + (rel ? x : 0), ny = num(tok, i++) + (rel ? y : 0);
                    path.cubicTo(2 * x - cx2, 2 * y - cy2, c, e, nx, ny); cx2 = c; cy2 = e; x = nx; y = ny; break; }
                default: i++;
            }
        }
        return path;
    }

    private static float num(java.util.List<String> tok, int i) { return Float.parseFloat(tok.get(i)); }
}
