package codes.xct.voice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Foreground service: keeps the bot core alive in background / in game,
// with the persistent notification Google Play policy requires.
// by ziko · Boss · XCT
public class BotService extends Service {
    public static final String ACTION_START = Vault.pkg() + ".START";
    public static final String ACTION_STOP = Vault.pkg() + ".STOP";
    public static final String ACTION_RESTART = Vault.pkg() + ".RESTART";
    private static final String CHANNEL = "xct_voice_bot";
    private static final int NOTIF_ID = 1001;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        AppState.initPrefs(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CHANNEL, Vault.chanName(),
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(Vault.chanDesc());
        nm.createNotificationChannel(ch);
    }

    private Notification notification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, BotService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setContentTitle(Vault.appName())
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_mic)
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Stop bot", stopPi).build())
                .build();
    }

    private void foreground(String text) {
        Notification n = notification(text);
        if (Build.VERSION.SDK_INT >= 34) {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            // Mic capture from overlay/game needs microphone FGS type on
            // Android 14+, otherwise AudioRecord silently gets nothing.
            if (AudioBridge.micPermission(this) && !AppState.muteMic)
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            try {
                startForeground(NOTIF_ID, n, type);
            } catch (Exception e) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            }
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotif(String text) {
        getSystemService(NotificationManager.class).notify(NOTIF_ID, notification(text));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopCore();
            return START_NOT_STICKY;
        }
        foreground("Bot starting...");
        if (ACTION_RESTART.equals(action)) {
            io.execute(() -> {
                stopCoreSync();
                ui.postDelayed(this::startCore, 1200);
            });
        } else {
            startCore();
        }
        return START_STICKY;
    }

    private void startCore() {
        String guardReason = Guard.check(this);
        if (guardReason != null) {
            updateNotif("instrumentation".equals(guardReason)
                    ? "Instrumentation detected — core blocked"
                    : "Modified copy blocked — get the original " + Vault.appName());
            AppState.botRunning = false;
            AudioBridge.stopAll();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        String[] acc = AccountStore.load(this);
        if (acc == null) {
            updateNotif("No guest account saved");
            AppState.botRunning = false;
            AudioBridge.stopAll();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        try {
            PowerManager pm = getSystemService(PowerManager.class);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "voice:bot");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(6 * 60 * 60 * 1000L);
        } catch (Exception ignored) {}
        io.execute(() -> {
            try {
                if (!Python.isStarted()) Python.start(new AndroidPlatform(this));
                Python.getInstance().getModule("xctcore")
                        .callAttr("start", acc[0], acc[1], getFilesDir().getAbsolutePath(), getApplicationInfo().nativeLibraryDir,
                                getSharedPreferences("xct", MODE_PRIVATE)
                                        .getString("version_override", ""), Vault.coreKey());
                AppState.botRunning = true;
                AudioBridge.apply(this);
                updateNotif("Bot connecting...");
                pollStatus();
            } catch (Exception e) {
                AppState.botRunning = false;
            AudioBridge.stopAll();
                updateNotif("Bot start failed: " + e.getMessage());
            }
        });
    }

    private void pollStatus() {
        io.execute(() -> {
            JSONObject st = CoreClient.get("/status");
            if (st.has("error")) {
                ui.postDelayed(this::pollStatus, 3000);
                return;
            }
            // Reconcile audio + FGS type (overlay toggles while in game).
            AudioBridge.apply(this);
            boolean inTeam = st.optBoolean("in_team");
            int accounts = st.optInt("accounts");
            String text = inTeam ? "Bot connected — in team"
                    : accounts > 0 ? "Bot connected — waiting for team code"
                    : "Bot logging in...";
            ui.post(() -> foreground(text));
            if (AppState.botRunning) ui.postDelayed(this::pollStatus, 15000);
        });
    }

    private void stopCoreSync() {
        try {
            if (Python.isStarted())
                Python.getInstance().getModule("xctcore").callAttr("stop");
        } catch (Exception ignored) {}
        AppState.botRunning = false;
            AudioBridge.stopAll();
    }

    private void stopCore() {
        io.execute(() -> {
            stopCoreSync();
            ui.post(() -> {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        });
    }

    @Override public void onDestroy() {
        AppState.botRunning = false;
            AudioBridge.stopAll();
        super.onDestroy();
    }
}
