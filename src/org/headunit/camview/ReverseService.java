package org.headunit.camview;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Listens to the head unit's MCU for reverse-gear changes (vendor class android.tw.john.TWCan, the
 * same channel the 360 app uses) and opens the viewer when reverse is engaged.
 */
public class ReverseService extends Service {
    private static final String TAG = "CamViewService";
    private static final long[] REASSERT_MS = {1200, 2500, 4000, 6000};   // the vendor 360 app also opens on reverse

    /** True while the car is in reverse; read by the activity when it is opened by hand. */
    static volatile boolean reversing;
    /** Set when the driver closes the viewer during a reverse, so it is not reopened until the next one. */
    static volatile boolean closedByUser;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Object twCan;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("cam", getString(R.string.app_name), NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, "cam")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle(getString(R.string.notification))
                .build();
        startForeground(1, n);
        subscribe();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // adb test hook: am startservice ... --es simulate on|off
        String sim = intent == null ? null : intent.getStringExtra("simulate");
        if (sim != null) onReverse(sim.equals("on"));
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void subscribe() {
        if (twCan != null) return;
        try {
            Class<?> can = Class.forName("android.tw.john.TWCan");
            Class<?> cb = Class.forName("android.tw.john.TWCan$ICallback");
            Object proxy = Proxy.newProxyInstance(cb.getClassLoader(), new Class<?>[]{cb}, new InvocationHandler() {
                @Override public Object invoke(Object p, Method m, Object[] a) {
                    if (m.getName().equals("onReverse")) onReverse(((Integer) a[0]) != 0);
                    return null;
                }
            });
            Object c = can.newInstance();
            Method open = can.getMethod("onCreate", Context.class, cb, boolean.class, boolean.class);
            Object ok = open.invoke(c, getApplicationContext(), proxy, false, false);
            Log.i(TAG, "TWCan subscribed: " + ok);
            if (Boolean.TRUE.equals(ok)) twCan = c;
        } catch (Throwable t) {
            Log.e(TAG, "TWCan subscribe failed", t);
        }
        if (twCan == null) handler.postDelayed(new Runnable() { public void run() { subscribe(); } }, 5000);
    }

    private void onReverse(boolean on) {
        Log.i(TAG, "reverse " + on);
        reversing = on;
        handler.removeCallbacksAndMessages(null);
        if (on) {
            closedByUser = false;
            open();
            for (long delay : REASSERT_MS) {
                handler.postDelayed(new Runnable() {
                    public void run() { if (reversing && !closedByUser) open(); }
                }, delay);
            }
        } else {
            MainActivity a = MainActivity.instance;
            if (a != null) a.reverseEnded();
        }
    }

    private void open() {
        MainActivity a = MainActivity.instance;
        if (a != null && a.resumed) {   // already on screen: relaunching would pause and reopen the camera
            a.reverseStarted();
            return;
        }
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("auto_reverse", true);
        startActivity(i);
    }
}
