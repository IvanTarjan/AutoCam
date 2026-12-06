package org.headunit.camview;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Settings card in the Android Auto / Material 3 dark style: switches and +/- steppers for the camera being shown. */
final class SettingsPanel extends FrameLayout {
    interface Host {
        MainActivity.View2 view();
        int viewIndex();                 // 0 front, 1 rear
        void selectView(int index);
        int modeIndex();                 // 0 focused, 1 wide
        void selectMode(int index);
        boolean guides();
        void setGuides(boolean on);
        void changed();
        void close();
    }

    private static final int CARD = 0xFF1F2128, ROW = 0xFF2B2E35, TEXT = 0xFFE3E3E8, DIM = 0xFFA9ACB4, PRIMARY = 0xFFA8C7FA;

    private final Host host;
    private final float density;
    private final TextView title;
    private final TextView[][] segments = new TextView[2][2];   // [row: camera, mode][option]
    private final List<Runnable> refreshers = new ArrayList<>();

    SettingsPanel(Context c, Host host) {
        super(c);
        this.host = host;
        density = c.getResources().getDisplayMetrics().density;
        setBackground(round(CARD, 28));

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20), dp(16), dp(20), dp(16));

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        title = new TextView(c);
        title.setTextColor(TEXT);
        title.setTextSize(20);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView close = pill("✕", 48, 22);
        close.setOnClickListener(new OnClickListener() { @Override public void onClick(View v) { SettingsPanel.this.host.close(); } });
        header.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        column.addView(header);

        // Which camera and which mode (focused / wide) the settings below apply to; selecting also shows it.
        column.addView(segmented(c, new int[]{R.string.front, R.string.rear}, 0));
        column.addView(segmented(c, new int[]{R.string.focused, R.string.wide}, 1));

        column.addView(switchRow(R.string.guides, new Toggle() {
            public boolean get() { return host.guides(); }
            public void set(boolean on) { host.setGuides(on); }
        }));
        column.addView(stepperRow(R.string.height, new Value() {
            public String text() { return String.format("%.2f m", host.view().height); }
            public void step(int d) { host.view().height += d * 0.05f; }
        }));
        column.addView(stepperRow(R.string.width, new Value() {
            public String text() { return String.format("%.2f m", host.view().halfWidth * 2); }
            public void step(int d) { host.view().halfWidth += d * 0.05f; }
        }));
        column.addView(stepperRow(R.string.pitch, new Value() {
            public String text() { return (int) host.view().lensPitch + "°"; }
            public void step(int d) { host.view().lensPitch += d * 2; }
        }));
        column.addView(stepperRow(R.string.fov, new Value() {
            public String text() { return (int) host.view().fov + "°"; }
            public void step(int d) { host.view().fov += d * 5; }
        }));
        column.addView(stepperRow(R.string.tilt, new Value() {
            public String text() { return (int) host.view().tilt + "°"; }
            public void step(int d) { host.view().tilt += d * 3; }
        }));
        column.addView(stepperRow(R.string.fisheye, new Value() {
            public String text() { return String.valueOf((int) host.view().focal); }
            public void step(int d) { host.view().focal += d * 10; }
        }));
        column.addView(switchRow(R.string.mirror, new Toggle() {
            public boolean get() { return host.view().mirror; }
            public void set(boolean on) { host.view().mirror = on; }
        }));

        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(column);
        addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    /** Re-reads every value; call when the panel opens or the camera being edited changes. */
    void refresh() {
        title.setText(R.string.settings);
        for (int i = 0; i < 2; i++) {
            styleSegment(segments[0][i], host.viewIndex() == i);
            styleSegment(segments[1][i], host.modeIndex() == i);
        }
        for (Runnable r : refreshers) r.run();
    }

    /** Two-option pill switch; row 0 picks the camera, row 1 the focused / wide mode. */
    private View segmented(Context c, int[] names, final int row) {
        LinearLayout seg = new LinearLayout(c);
        seg.setBackground(round(ROW, 24));
        seg.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (int i = 0; i < 2; i++) {
            final int index = i;
            TextView t = new TextView(c);
            t.setText(names[i]);
            t.setTextSize(17);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (row == 0) host.selectView(index); else host.selectMode(index);
                    refresh();
                }
            });
            segments[row][i] = t;
            seg.addView(t, new LinearLayout.LayoutParams(0, dp(48), 1f));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(8);
        seg.setLayoutParams(lp);
        return seg;
    }

    private void styleSegment(TextView t, boolean selected) {
        t.setBackground(selected ? round(PRIMARY, 20) : null);
        t.setTextColor(selected ? 0xFF062E6F : TEXT);
    }

    private interface Value { String text(); void step(int direction); }
    private interface Toggle { boolean get(); void set(boolean on); }

    private View stepperRow(int label, final Value v) {
        LinearLayout row = row(label);
        final TextView value = new TextView(getContext());
        value.setTextColor(TEXT);
        value.setTextSize(17);
        value.setGravity(Gravity.CENTER);
        TextView minus = pill("−", 48, 24), plus = pill("+", 48, 24);
        minus.setOnClickListener(stepper(v, -1));
        plus.setOnClickListener(stepper(v, 1));
        row.addView(minus, new LinearLayout.LayoutParams(dp(56), dp(48)));
        row.addView(value, new LinearLayout.LayoutParams(dp(84), -2));
        row.addView(plus, new LinearLayout.LayoutParams(dp(56), dp(48)));
        refreshers.add(new Runnable() { public void run() { value.setText(v.text()); } });
        return row;
    }

    private OnClickListener stepper(final Value v, final int dir) {
        return new OnClickListener() {
            @Override public void onClick(View x) { v.step(dir); host.changed(); refresh(); }
        };
    }

    private View switchRow(int label, final Toggle t) {
        LinearLayout row = row(label);
        final Switch sw = new Switch(getContext());
        sw.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { t.set(!t.get()); host.changed(); refresh(); }
        });
        row.addView(sw, new LinearLayout.LayoutParams(dp(60), dp(34)));
        refreshers.add(new Runnable() { public void run() { sw.on = t.get(); sw.invalidate(); } });
        return row;
    }

    private LinearLayout row(int label) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(round(ROW, 20));
        row.setPadding(dp(18), 0, dp(12), 0);
        TextView name = new TextView(getContext());
        name.setText(label);
        name.setTextColor(TEXT);
        name.setTextSize(17);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(64));
        lp.topMargin = dp(8);
        row.setLayoutParams(lp);
        return row;
    }

    private TextView pill(String text, int sizeDp, int textSp) {
        TextView t = new TextView(getContext());
        t.setText(text);
        t.setTextColor(TEXT);
        t.setTextSize(textSp);
        t.setGravity(Gravity.CENTER);
        t.setBackground(round(0xFF3A3E47, 16));
        return t;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int v) { return (int) (v * density + 0.5f); }

    /** Material 3 style switch: pill track with a round knob. */
    private static final class Switch extends View {
        boolean on;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Switch(Context c) { super(c); }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            paint.setColor(on ? PRIMARY : 0xFF43474E);
            r.set(0, 0, w, h);
            cv.drawRoundRect(r, h / 2, h / 2, paint);
            paint.setColor(on ? 0xFF062E6F : 0xFF9AA0A8);
            float kr = h * (on ? 0.36f : 0.28f);
            cv.drawCircle(on ? w - h / 2 : h / 2, h / 2, kr, paint);
        }
    }
}
