package org.headunit.camview;

import android.content.Intent;
import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * Does nothing with notifications. The system binds enabled listeners very early after boot, so this
 * brings the process up (and starts the reverse listener) well before BOOT_COMPLETED reaches the app.
 * Enabled with: cmd notification allow_listener org.headunit.camview/.EarlyStartListener
 */
public class EarlyStartListener extends NotificationListenerService {
    @Override public void onCreate() {
        super.onCreate();
        Log.i("CamView", "EarlyStartListener created");
        startForegroundService(new Intent(this, ReverseService.class));
    }

    @Override public void onListenerConnected() {
        Log.i("CamView", "EarlyStartListener connected");
        startForegroundService(new Intent(this, ReverseService.class));
    }
}
