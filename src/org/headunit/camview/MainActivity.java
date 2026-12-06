package org.headunit.camview;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.content.Intent;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Collections;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.opengles.GL10;

/**
 * Front/rear camera viewer for the head unit. Camera 0 delivers a 2x2 mosaic of the four AHD inputs
 * (front top-left, rear top-right); each tile is a ~190 degree fisheye that is flattened in a shader.
 *
 * Opened by ReverseService when the car goes into reverse: shows the rear camera, and once reverse
 * ends shows the front camera for 10 seconds unless "Keep on" is pressed.
 */
public class MainActivity extends Activity {
    private static final String TAG = "CamView";
    private static final int BUF_W = 2560, BUF_H = 1440;   // mosaic size; each tile is 1280x720
    private static final int FRONT_SECONDS = 10;

    static volatile MainActivity instance;
    /** True while the viewer is the visible, resumed activity. */
    volatile boolean resumed;

    private enum Mode { MANUAL, REAR_AUTO, FRONT_TIMER, FRONT_HOLD }

    /** Per-view tuning, in tile pixels / degrees. */
    static final class View2 {
        float fov, tilt, focal, cx, cy, radius; boolean mirror;
        // Ground guide lines: camera height and lens pitch below the horizon (metres / degrees), half car width.
        float height, lensPitch, halfWidth;
        boolean guides = true;   // draw the ground guide lines
        boolean wide;            // this is the wide set: picture is bent so it fills the frame (not saved, fixed per set)
        View2(float fov, float tilt, float focal, float cx, float cy, float radius, boolean mirror,
              float height, float lensPitch, float halfWidth) {
            this.fov = fov; this.tilt = tilt; this.focal = focal; this.cx = cx; this.cy = cy;
            this.radius = radius; this.mirror = mirror;
            this.height = height; this.lensPitch = lensPitch; this.halfWidth = halfWidth;
        }
    }

    // The lens axis sits about 26 deg below the horizon (measured from the horizon in the raw rear frame).
    // Every camera has two complete settings sets: focused (index 0) and wide (index 1).
    private final View2[][] sets = {{defaults(0, false), defaults(0, true)}, {defaults(1, false), defaults(1, true)}};
    private final boolean[] wideMode = new boolean[2];   // which set each camera is showing

    private static View2 defaults(int i, boolean wide) {
        View2 v = i == 0 ? new View2(100, 8, 353, 630, 350, 600, true, 0.65f, 26, 0.89f)    // front
                         : new View2(100, 8, 353, 630, 350, 600, true, 0.90f, 26, 0.89f);   // rear
        if (wide) { v.fov = 135; v.wide = true; }
        return v;
    }

    private View2 cur() { return sets[current][wideMode[current] ? 1 : 0]; }
    private volatile int debug;
    private int current = 1;   // 0 front, 1 rear
    private Mode mode = Mode.MANUAL;
    private int secondsLeft;

    private SharedPreferences prefs;
    private GLSurfaceView gl;
    private SideButton keepButton, wideButton;
    private SettingsPanel settings;
    private TextView viewLabel;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler handler;
    private CameraDevice camera;
    private CameraCaptureSession session;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        instance = this;
        Log.i(TAG, "onCreate");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        if (prefs.getInt("ver", 0) < 3) prefs.edit().clear().putInt("ver", 3).apply();   // v2 changed the default tilt
        for (int i = 0; i < 2; i++) load(i);
        applyTuningExtras(getIntent());

        gl = new GLSurfaceView(this);
        gl.setEGLContextClientVersion(2);
        gl.setEGLConfigChooser(new MsaaChooser());   // smooth edges on the guide lines
        gl.setRenderer(new Renderer());
        gl.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);

        // Camera area (left) and a slim button bar (right, ~10% of the screen).
        FrameLayout camArea = new FrameLayout(this);
        camArea.addView(gl, new FrameLayout.LayoutParams(-1, -1));
        gl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {   // tap the picture: front <-> rear (or just close the settings)
                if (settings.getVisibility() == View.VISIBLE) settings.setVisibility(View.GONE);
                else manualView(1 - current);
            }
        });

        viewLabel = new TextView(this);
        viewLabel.setTextColor(0xFFE3E3E8);
        viewLabel.setTextSize(15);
        viewLabel.setPadding(dp(18), dp(8), dp(18), dp(8));
        GradientDrawable chip = new GradientDrawable();
        chip.setColor(0xB3202228);
        chip.setCornerRadius(dp(20));
        viewLabel.setBackground(chip);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = dp(14);
        camArea.addView(viewLabel, lp);

        // Settings card, hidden until "Ajustes" is pressed.
        settings = new SettingsPanel(this, new SettingsPanel.Host() {
            public View2 view() { return cur(); }
            public int modeIndex() { return wideMode[current] ? 1 : 0; }
            public void selectMode(int index) { setWide(index == 1); }
            public int viewIndex() { return current; }
            public void selectView(int index) { manualView(index); }
            public boolean guides() { return cur().guides; }
            public void setGuides(boolean on) { cur().guides = on; }
            public void changed() { MainActivity.this.changed(); }
            public void close() { settings.setVisibility(View.GONE); }
        });
        settings.setVisibility(View.GONE);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                getResources().getDisplayMetrics().widthPixels * 46 / 100, -1, Gravity.END);
        sp.setMargins(dp(12), dp(12), dp(12), dp(12));
        camArea.addView(settings, sp);

        // Button bar: only the buttons that apply fill its full height ("Mantener" only during the front countdown).
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xFF14161A);
        int pad = dp(8);
        bar.setPadding(pad, pad, pad, pad);
        bar.addView(sideButton(new SideButton(this, SideButton.Icon.CLOSE, SideButton.Tone.DANGER, getString(R.string.close),
                new Runnable() { public void run() { closeByUser(); } })));
        keepButton = new SideButton(this, SideButton.Icon.KEEP, SideButton.Tone.NEUTRAL, getString(R.string.keep),
                new Runnable() { public void run() { keepOn(); } });
        keepButton.setVisibility(View.GONE);
        bar.addView(sideButton(keepButton));
        wideButton = new SideButton(this, SideButton.Icon.FOCUS, SideButton.Tone.NEUTRAL, getString(R.string.focused), new Runnable() {
            public void run() { setWide(!wideMode[current]); } });
        bar.addView(sideButton(wideButton));
        // Settings is half as tall as it was with three buttons (a third of the bar -> a sixth).
        SideButton settingsButton = new SideButton(this, SideButton.Icon.SETTINGS, SideButton.Tone.NEUTRAL, getString(R.string.settings),
                new Runnable() { public void run() { toggleSettings(); } });
        LinearLayout.LayoutParams slp = sideParams();
        slp.weight = 0.4f;
        settingsButton.setLayoutParams(slp);
        bar.addView(settingsButton);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(0xFF14161A);
        LinearLayout.LayoutParams camParams = new LinearLayout.LayoutParams(0, -1, 1f);
        camParams.setMargins(dp(8), dp(8), 0, dp(8));
        root.addView(camArea, camParams);
        int barWidth = getResources().getDisplayMetrics().widthPixels / 10;
        root.addView(bar, new LinearLayout.LayoutParams(barWidth, -1));
        setContentView(root);

        handleIntent(getIntent());
        startForegroundService(new Intent(this, ReverseService.class));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onDestroy() {
        if (instance == this) instance = null;
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** Picks an RGBA8 OpenGL ES 2 config with 4x multisampling, falling back to no multisampling. */
    private static final class MsaaChooser implements GLSurfaceView.EGLConfigChooser {
        @Override public EGLConfig chooseConfig(EGL10 egl, EGLDisplay display) {
            for (int samples : new int[]{4, 2, 0}) {
                int[] attrs = {
                    EGL10.EGL_RENDERABLE_TYPE, 4,   // EGL_OPENGL_ES2_BIT
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
                    EGL10.EGL_SAMPLE_BUFFERS, samples > 0 ? 1 : 0, EGL10.EGL_SAMPLES, samples,
                    EGL10.EGL_NONE};
                EGLConfig[] out = new EGLConfig[1];
                int[] n = new int[1];
                if (egl.eglChooseConfig(display, attrs, out, 1, n) && n[0] > 0) {
                    Log.i(TAG, "EGL config with " + samples + " samples");
                    return out[0];
                }
            }
            throw new IllegalStateException("no EGL config");
        }
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private SideButton sideButton(SideButton b) {
        b.setLayoutParams(sideParams());
        return b;
    }

    private LinearLayout.LayoutParams sideParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1f);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        return lp;
    }

    // --- state machine -------------------------------------------------------------------------

    private void handleIntent(Intent intent) {
        if (intent.getBooleanExtra("auto_reverse", false) || ReverseService.reversing) {
            enter(Mode.REAR_AUTO);
        } else {
            String v = intent.getStringExtra("view");
            if (v != null) current = v.equals("front") ? 0 : 1;
            enter(Mode.MANUAL);
        }
    }

    private void enter(Mode m) {
        mode = m;
        ui.removeCallbacks(tick);
        switch (m) {
            case REAR_AUTO: current = 1; break;
            case FRONT_TIMER: current = 0; secondsLeft = FRONT_SECONDS; ui.postDelayed(tick, 1000); break;
            case FRONT_HOLD: current = 0; break;
            default: break;
        }
        keepButton.setVisibility(m == Mode.FRONT_TIMER ? View.VISIBLE : View.GONE);
        refreshKeepLabel();
        changed();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (--secondsLeft <= 0) { finishAndRemoveTask(); return; }
            refreshKeepLabel();
            ui.postDelayed(this, 1000);
        }
    };

    private void refreshKeepLabel() {
        keepButton.setLabel(getString(R.string.keep_countdown, secondsLeft));
    }

    /** Called by ReverseService on the main thread when reverse is engaged and the viewer is already visible. */
    void reverseStarted() { enter(Mode.REAR_AUTO); }

    /** Called by ReverseService on the main thread when the car leaves reverse. */
    void reverseEnded() {
        if (mode == Mode.REAR_AUTO) enter(Mode.FRONT_TIMER);
    }

    private void keepOn() { enter(Mode.FRONT_HOLD); }

    private void closeByUser() {
        if (ReverseService.reversing) ReverseService.closedByUser = true;
        finishAndRemoveTask();
    }

    private void manualView(int view) {
        if (mode != Mode.MANUAL) enter(Mode.FRONT_HOLD);   // taking over: no more automatic closing
        current = view;
        changed();
    }

    // --- tuning --------------------------------------------------------------------------------

    private void applyTuningExtras(Intent in) {
        debug = in.getIntExtra("debug", 0);
        String reset = in.getStringExtra("reset");   // "front", "rear" or "all": back to the built-in values
        if (reset != null) {
            for (int i = 0; i < 2; i++) {
                if (!reset.equals("all") && !reset.equals(i == 0 ? "front" : "rear")) continue;
                sets[i][0] = defaults(i, false);
                sets[i][1] = defaults(i, true);
                wideMode[i] = false;
                SharedPreferences.Editor e = prefs.edit();
                e.remove(key(i, "wide"));
                for (int m = 0; m < 2; m++)
                    for (String f : new String[]{"fov", "tilt", "lens", "cx", "cy", "mirror", "height", "pitch", "width", "guides"}) e.remove(key(i, m, f));
                e.apply();
            }
        }
        String v = in.getStringExtra("view");
        int idx = v == null ? current : (v.equals("front") ? 0 : 1);
        View2 w = sets[idx][wideMode[idx] ? 1 : 0];
        boolean any = false;
        if (in.hasExtra("fov")) { w.fov = Float.parseFloat(in.getStringExtra("fov")); any = true; }
        if (in.hasExtra("tilt")) { w.tilt = Float.parseFloat(in.getStringExtra("tilt")); any = true; }
        if (in.hasExtra("lens")) { w.focal = Float.parseFloat(in.getStringExtra("lens")); any = true; }
        if (in.hasExtra("cx")) { w.cx = Float.parseFloat(in.getStringExtra("cx")); any = true; }
        if (in.hasExtra("cy")) { w.cy = Float.parseFloat(in.getStringExtra("cy")); any = true; }
        if (in.hasExtra("mirror")) { w.mirror = in.getStringExtra("mirror").equals("1"); any = true; }
        if (in.hasExtra("height")) { w.height = Float.parseFloat(in.getStringExtra("height")); any = true; }
        if (in.hasExtra("width")) { w.halfWidth = Float.parseFloat(in.getStringExtra("width")) / 2; any = true; }
        if (in.hasExtra("pitch")) { w.lensPitch = Float.parseFloat(in.getStringExtra("pitch")); any = true; }
        if (any) save(idx);
    }

    private static String key(int cam, String name) { return (cam == 0 ? "front." : "rear.") + name; }
    private static String key(int cam, int mode, String name) { return (cam == 0 ? "front." : "rear.") + (mode == 1 ? "w." : "") + name; }

    private void load(int i) {
        wideMode[i] = prefs.getBoolean(key(i, "wide"), false);
        for (int m = 0; m < 2; m++) {
            View2 w = sets[i][m];
            w.fov = prefs.getFloat(key(i, m, "fov"), w.fov);
            w.tilt = prefs.getFloat(key(i, m, "tilt"), w.tilt);
            w.focal = prefs.getFloat(key(i, m, "lens"), w.focal);
            w.cx = prefs.getFloat(key(i, m, "cx"), w.cx);
            w.cy = prefs.getFloat(key(i, m, "cy"), w.cy);
            w.mirror = prefs.getBoolean(key(i, m, "mirror"), w.mirror);
            w.height = prefs.getFloat(key(i, m, "height"), w.height);
            w.lensPitch = prefs.getFloat(key(i, m, "pitch"), w.lensPitch);
            w.halfWidth = prefs.getFloat(key(i, m, "width"), w.halfWidth);
            w.guides = prefs.getBoolean(key(i, m, "guides"), w.guides);
        }
    }

    private void save(int i) {
        SharedPreferences.Editor e = prefs.edit().putBoolean(key(i, "wide"), wideMode[i]);
        for (int m = 0; m < 2; m++) {
            View2 w = sets[i][m];
            e.putFloat(key(i, m, "fov"), w.fov).putFloat(key(i, m, "tilt"), w.tilt).putFloat(key(i, m, "lens"), w.focal)
                    .putFloat(key(i, m, "cx"), w.cx).putFloat(key(i, m, "cy"), w.cy).putBoolean(key(i, m, "mirror"), w.mirror)
                    .putFloat(key(i, m, "height"), w.height).putFloat(key(i, m, "pitch"), w.lensPitch)
                    .putFloat(key(i, m, "width"), w.halfWidth).putBoolean(key(i, m, "guides"), w.guides);
        }
        e.apply();
    }

    private void changed() {
        save(current);
        viewLabel.setText(current == 0 ? R.string.front : R.string.rear);
        wideButton.setLabel(getString(wideMode[current] ? R.string.wide : R.string.focused));
        wideButton.setActive(wideMode[current]);
        wideButton.setIcon(wideMode[current] ? SideButton.Icon.WIDE : SideButton.Icon.FOCUS);
        if (settings.getVisibility() == View.VISIBLE) settings.refresh();
    }

    private void setWide(boolean on) {
        wideMode[current] = on;
        changed();
    }

    private void toggleSettings() {
        boolean show = settings.getVisibility() != View.VISIBLE;
        settings.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) settings.refresh();
    }

        private float fovOf(View2 v) { return v.fov; }

    // --- camera --------------------------------------------------------------------------------

    @Override protected void onResume() { super.onResume(); resumed = true; gl.onResume(); }

    @Override protected void onPause() {
        resumed = false;
        gl.onPause();
        closeCamera();
        super.onPause();
    }

    private void openCamera(final Surface surface) {
        Log.i(TAG, "opening camera");
        if (thread == null) {
            thread = new HandlerThread("cam");
            thread.start();
            handler = new Handler(thread.getLooper());
        }
        try {
            CameraManager m = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            m.openCamera("0", new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) {
                    Log.i(TAG, "camera opened");
                    camera = d;
                    try {
                        final CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(surface);
                        d.createCaptureSession(Collections.singletonList(surface), new CameraCaptureSession.StateCallback() {
                            @Override public void onConfigured(CameraCaptureSession s) {
                                Log.i(TAG, "session configured");
                                session = s;
                                try { s.setRepeatingRequest(b.build(), null, handler); }
                                catch (Exception e) { Log.e(TAG, "repeating", e); }
                            }
                            @Override public void onConfigureFailed(CameraCaptureSession s) { Log.e(TAG, "configure failed"); }
                        }, handler);
                    } catch (Exception e) { Log.e(TAG, "session", e); }
                }
                @Override public void onDisconnected(CameraDevice d) { d.close(); }
                @Override public void onError(CameraDevice d, int error) { Log.e(TAG, "camera error " + error); d.close(); }
            }, handler);
        } catch (Exception e) {
            Log.e(TAG, "open", e);
        }
    }

    private void closeCamera() {
        if (session != null) { session.close(); session = null; }
        if (camera != null) { camera.close(); camera = null; }
    }

    private final class Renderer implements GLSurfaceView.Renderer {
        private static final String VERT =
            "attribute vec2 aPos; varying vec2 vUv;"
          + "void main(){ vUv = aPos; gl_Position = vec4(aPos, 0.0, 1.0); }";
        private static final String FRAG =
            "#extension GL_OES_EGL_image_external : require\n"
          + "precision highp float;\n"
          + "uniform samplerExternalOES uTex; uniform mat4 uTexMatrix;\n"
          + "uniform vec2 uTexSize, uTileOrigin, uCenter;\n"
          + "uniform float uF, uTanHalf, uAspect, uTilt, uMirror, uRadius, uDebug, uBend;\n"
          + "varying vec2 vUv;\n"
          + "void main(){\n"
          + "  if (uDebug > 0.5) { vec2 q = vUv * 0.5 + 0.5; if (uDebug > 1.5) { gl_FragColor = texture2D(uTex, q); } else { vec4 t0 = uTexMatrix * vec4(q, 0.0, 1.0); gl_FragColor = texture2D(uTex, t0.xy); } return; }\n"
          + "  vec2 p = vUv; if (uMirror > 0.5) p.x = -p.x;\n"
          + "  vec3 ray = normalize(vec3(p.x * uTanHalf, p.y * uTanHalf / uAspect, 1.0));\n"
          + "  if (uBend > 0.5) {\n"                              // wide mode: angles map linearly to the screen, no black corners
          + "    float h = atan(uTanHalf); float az = p.x * h, el = p.y * h / uAspect;\n"
          + "    ray = vec3(sin(az) * cos(el), sin(el), cos(az) * cos(el));\n"
          + "  }\n"
          + "  float c = cos(uTilt), s = sin(uTilt);\n"          // tilt > 0 looks up from the lens axis
          + "  ray = vec3(ray.x, c * ray.y + s * ray.z, -s * ray.y + c * ray.z);\n"
          + "  float theta = acos(clamp(ray.z, -1.0, 1.0));\n"
          + "  float r = uF * theta;\n"                          // equidistant fisheye
          + "  if (r > uRadius) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; }\n"
          + "  vec2 d = normalize(ray.xy + vec2(1e-6));\n"
          + "  vec2 tp = uCenter + r * vec2(d.x, -d.y);\n"       // image y grows downward
          + "  vec2 st = (uTileOrigin + tp) / uTexSize;\n"
          + "  gl_FragColor = texture2D(uTex, st);\n"
          + "}\n";

        private static final String LINE_VERT =
            "attribute vec2 aPos; attribute vec4 aColor; varying vec4 vColor;"
          + "void main(){ vColor = aColor; gl_Position = vec4(aPos, 0.0, 1.0); }";
        private static final String LINE_FRAG =
            "precision mediump float; varying vec4 vColor; void main(){ gl_FragColor = vColor; }";

        // Rounded-corner mask: paints the surrounding background colour outside a rounded rectangle.
        private static final String MASK_FRAG =
            "precision mediump float; uniform vec2 uSize; uniform float uRadius;\n"
          + "void main(){ vec2 p = abs(gl_FragCoord.xy - uSize * 0.5) - (uSize * 0.5 - vec2(uRadius));\n"
          + "  float d = length(max(p, 0.0)) - uRadius;\n"
          + "  gl_FragColor = vec4(0.078, 0.086, 0.102, smoothstep(-0.5, 0.5, d)); }";

        private int maskProgram, viewW, viewH;
        private int lineProgram;
        private final float[] lineData = new float[6 * 8000];
        private final FloatBuffer lineBuf = ByteBuffer.allocateDirect(lineData.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        private int lineVertices;

        private int program, texId;
        private int uBend, uDebug, uTexMatrix, uTexSize, uTileOrigin, uCenter, uF, uTanHalf, uAspect, uTilt, uMirror, uRadius;
        private SurfaceTexture st;
        private final float[] matrix = new float[16];
        private float aspect = 16f / 9f;
        private final FloatBuffer quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();

        @Override public void onSurfaceCreated(GL10 g, EGLConfig c) {
            quad.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
            program = link(VERT, FRAG);
            lineProgram = link(LINE_VERT, LINE_FRAG);
            maskProgram = link(VERT, MASK_FRAG);
            uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix");
            uTexSize = GLES20.glGetUniformLocation(program, "uTexSize");
            uTileOrigin = GLES20.glGetUniformLocation(program, "uTileOrigin");
            uCenter = GLES20.glGetUniformLocation(program, "uCenter");
            uF = GLES20.glGetUniformLocation(program, "uF");
            uTanHalf = GLES20.glGetUniformLocation(program, "uTanHalf");
            uAspect = GLES20.glGetUniformLocation(program, "uAspect");
            uTilt = GLES20.glGetUniformLocation(program, "uTilt");
            uMirror = GLES20.glGetUniformLocation(program, "uMirror");
            uRadius = GLES20.glGetUniformLocation(program, "uRadius");
            uDebug = GLES20.glGetUniformLocation(program, "uDebug");
            uBend = GLES20.glGetUniformLocation(program, "uBend");

            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0);
            texId = t[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            st = new SurfaceTexture(texId);
            st.setDefaultBufferSize(BUF_W, BUF_H);
            openCamera(new Surface(st));
        }

        @Override public void onSurfaceChanged(GL10 g, int w, int h) {
            GLES20.glViewport(0, 0, w, h);
            aspect = (float) w / h;
            viewW = w; viewH = h;
        }

        private boolean firstFrameLogged;

        @Override public void onDrawFrame(GL10 g) {
            st.updateTexImage();
            if (!firstFrameLogged && st.getTimestamp() != 0) { firstFrameLogged = true; Log.i(TAG, "first frame"); }
            st.getTransformMatrix(matrix);
            View2 v = cur();
            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId);
            GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, matrix, 0);
            GLES20.glUniform2f(uTexSize, BUF_W, BUF_H);
            GLES20.glUniform2f(uTileOrigin, current == 0 ? 0 : 1280, 0);
            GLES20.glUniform2f(uCenter, v.cx, v.cy);
            GLES20.glUniform1f(uF, v.focal);
            GLES20.glUniform1f(uTanHalf, (float) Math.tan(Math.toRadians(fovOf(v) / 2)));
            GLES20.glUniform1f(uAspect, aspect);
            GLES20.glUniform1f(uTilt, (float) Math.toRadians(v.tilt));
            GLES20.glUniform1f(uMirror, v.mirror ? 1f : 0f);
            GLES20.glUniform1f(uRadius, v.radius);
            GLES20.glUniform1f(uDebug, debug);
            GLES20.glUniform1f(uBend, v.wide ? 1f : 0f);
            int pos = GLES20.glGetAttribLocation(program, "aPos");
            GLES20.glEnableVertexAttribArray(pos);
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 8, quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            if (v.guides && debug == 0) drawGuides(v);
            drawCornerMask();
        }

        private void drawCornerMask() {
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUseProgram(maskProgram);
            GLES20.glUniform2f(GLES20.glGetUniformLocation(maskProgram, "uSize"), viewW, viewH);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(maskProgram, "uRadius"), dp(22));
            int pos = GLES20.glGetAttribLocation(maskProgram, "aPos");
            GLES20.glEnableVertexAttribArray(pos);
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 8, quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            GLES20.glDisable(GLES20.GL_BLEND);
        }

        /**
         * Ground guide in the Android Auto style: a row of short rounded-end segments along each side of the car,
         * each one a single solid colour (soft red near, amber, green far), plus a few rounded distance ticks.
         */
        private void drawGuides(View2 v) {
            lineVertices = 0;
            final float w = v.halfWidth;
            // Everything is laid out on the screen, ignoring perspective: every gap between two pieces is the same
            // size and every piece has the same thickness. Only the positions come from the ground projection.
            final float zStart = 0.5f, zEnd = 4.5f;
            final int segments = 8;
            float yStart = groundY(v, zStart), yEnd = groundY(v, zEnd);
            float pitchY = (yEnd - yStart) / segments, halfGap = pitchY * 0.3f;
            float[] gapA = ground(v, w, zAtY(v, yStart + pitchY * 2 - halfGap)), gapB = ground(v, w, zAtY(v, yStart + pitchY * 2 + halfGap));
            final float gap = (float) Math.hypot(gapB[0] - gapA[0], gapB[1] - gapA[1]);   // the one gap size, in screen units
            final float r = 0.022f;                                                          // the one half-thickness

            for (int i = 0; i < segments; i++) {
                float za = zAtY(v, yStart + pitchY * i + (i == 0 ? 0 : halfGap));
                float zb = zAtY(v, yStart + pitchY * (i + 1) - (i == segments - 1 ? 0 : halfGap));   // the last one reaches the corner
                float[] c = color((za + zb) / 2);
                for (int side = -1; side <= 1; side += 2) {
                    float[] p0 = ground(v, side * w, za), p1 = ground(v, side * w, zb);
                    capsule(p0[0], p0[1], p1[0], p1[1], r, c);
                }
            }
            // Distance bars between every second pair of segments, each one a single line kept one gap away from the
            // side lines.
            for (int k = 2; k < segments; k += 2) {   // no bar at the far end
                float z = zAtY(v, yStart + pitchY * k);
                float[] c = color(z), l = ground(v, -w, z), rt = ground(v, w, z);
                float full = (float) Math.hypot(rt[0] - l[0], rt[1] - l[1]);
                float ux = (rt[0] - l[0]) / full, uy = (rt[1] - l[1]) / full;
                float inset = gap;
                if (full - 2 * inset <= 0) continue;
                capsule(l[0] + ux * inset, l[1] + uy * inset, rt[0] - ux * inset, rt[1] - uy * inset, r, c);
            }

            lineBuf.clear();
            lineBuf.put(lineData, 0, lineVertices * 6).position(0);
            GLES20.glEnable(GLES20.GL_BLEND);
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
            GLES20.glUseProgram(lineProgram);
            int pos = GLES20.glGetAttribLocation(lineProgram, "aPos");
            int col = GLES20.glGetAttribLocation(lineProgram, "aColor");
            GLES20.glEnableVertexAttribArray(pos);
            GLES20.glEnableVertexAttribArray(col);
            lineBuf.position(0);
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 24, lineBuf);
            lineBuf.position(2);
            GLES20.glVertexAttribPointer(col, 4, GLES20.GL_FLOAT, false, 24, lineBuf);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, lineVertices);
            GLES20.glDisableVertexAttribArray(pos);
            GLES20.glDisableVertexAttribArray(col);
            GLES20.glDisable(GLES20.GL_BLEND);
        }

        /** Ground point -> screen in square units (x already multiplied by the aspect ratio). */
        private float[] ground(View2 v, float x, float z) {
            float[] o = new float[2];
            if (!project(v, x, z, o)) return new float[]{0, -2};
            return new float[]{o[0] * aspect, o[1]};
        }

        /** Rounded-end line between two screen points (square units), one solid colour. */
        private void capsule(float ax, float ay, float bx, float by, float r, float[] rgba) {
            float dx = bx - ax, dy = by - ay, len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len > 1e-6f) {
                float nx = -dy / len, ny = dx / len;
                float[][] q = {{ax + nx * r, ay + ny * r}, {ax - nx * r, ay - ny * r},
                               {bx - nx * r, by - ny * r}, {bx + nx * r, by + ny * r}};
                tri(q[0], q[1], q[2], rgba); tri(q[0], q[2], q[3], rgba);
            }
            // Half discs only (no overlap with the body), so the translucent colour is even everywhere.
            if (len > 1e-6f) { cap(ax, ay, r, -dx / len, -dy / len, rgba); cap(bx, by, r, dx / len, dy / len, rgba); }
        }

        /** Half disc centred on (cx, cy), bulging in direction (dx, dy). */
        private void cap(float cx, float cy, float r, float dx, float dy, float[] rgba) {
            final int n = 8;
            double base = Math.atan2(dy, dx) - Math.PI / 2;
            for (int i = 0; i < n; i++) {
                double t0 = base + Math.PI * i / n, t1 = base + Math.PI * (i + 1) / n;
                tri(new float[]{cx, cy}, new float[]{cx + r * (float) Math.cos(t0), cy + r * (float) Math.sin(t0)},
                    new float[]{cx + r * (float) Math.cos(t1), cy + r * (float) Math.sin(t1)}, rgba);
            }
        }

        /** One triangle given in square screen units (x already multiplied by the aspect ratio). */
        private void tri(float[] p, float[] q, float[] r, float[] rgba) {
            vertex(new float[]{p[0] / aspect, p[1]}, rgba);
            vertex(new float[]{q[0] / aspect, q[1]}, rgba);
            vertex(new float[]{r[0] / aspect, r[1]}, rgba);
        }

        private void vertex(float[] p, float[] rgba) {
            if ((lineVertices + 1) * 6 > lineData.length) return;
            int o = lineVertices * 6;
            lineData[o] = p[0]; lineData[o + 1] = p[1];
            lineData[o + 2] = rgba[0]; lineData[o + 3] = rgba[1]; lineData[o + 4] = rgba[2]; lineData[o + 5] = rgba[3];
            lineVertices++;
        }

        // Pure signal colours: red when close, yellow in the middle, green when there is room.
        private final float[] RED = {0.90f, 0.15f, 0.13f, 0.72f}, YELLOW = {1f, 0.84f, 0f, 0.72f}, GREEN = {0f, 0.78f, 0.33f, 0.72f};

        private float[] color(float z) { return z < 1.6f ? RED : z < 3.1f ? YELLOW : GREEN; }   // alpha is set in the arrays

        /** Screen height of the ground point z metres ahead, on the car's centre line. */
        private float groundY(View2 v, float z) {
            float[] o = new float[2];
            return project(v, 0, z, o) ? o[1] : -2f;
        }

        /** Inverse of groundY (the ground rises on screen with distance): bisection. */
        private float zAtY(View2 v, float y) {
            float lo = 0.1f, hi = 30f;
            for (int i = 0; i < 30; i++) {
                float mid = (lo + hi) / 2;
                if (groundY(v, mid) < y) lo = mid; else hi = mid;
            }
            return (lo + hi) / 2;
        }

        /** Ground point -> screen (-1..1) for the flattened view; false if it is behind the camera. */
        private boolean project(View2 v, float x, float z, float[] out) {
            double pitch = Math.toRadians(v.lensPitch - v.tilt);   // virtual camera pitch below the horizon
            double yc = -v.height * Math.cos(pitch) + z * Math.sin(pitch);
            double zc = v.height * Math.sin(pitch) + z * Math.cos(pitch);
            if (zc < 0.05) return false;
            double half = Math.toRadians(fovOf(v) / 2);
            if (v.wide) {   // same angle-linear mapping as the shader
                double rho = Math.sqrt(x * x + yc * yc + zc * zc);
                out[0] = (float) (Math.atan2(x, zc) / half);
                out[1] = (float) (Math.asin(yc / rho) / (half / aspect));
            } else {
                double th = Math.tan(half);
                out[0] = (float) (x / (zc * th));
                out[1] = (float) (yc / (zc * th / aspect));
            }
            return true;
        }

        private int link(String vs, String fs) {
            int v = compile(GLES20.GL_VERTEX_SHADER, vs), f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, v);
            GLES20.glAttachShader(p, f);
            GLES20.glLinkProgram(p);
            return p;
        }

        private int compile(int type, String src) {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
            return s;
        }
    }
}
