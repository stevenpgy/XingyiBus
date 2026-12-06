package tw.xingyi.busmonitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 前景服務：每分鐘讀取一次站牌，更新常駐通知，並依設定跳出提醒通知。
 * 啟動後達到設定分鐘數會自動停止，避免忘記關閉。
 */
public class MonitorService extends Service {

    public static final String ACTION_START = "tw.xingyi.busmonitor.START";
    public static final String ACTION_STOP = "tw.xingyi.busmonitor.STOP";

    private static final String CH_STATUS = "status";
    private static final String CH_ALERT = "alert";
    private static final int ID_STATUS = 1;
    private static final int ID_ALERT = 2;
    private static final long INTERVAL_MS = 60_000L;

    public static volatile boolean running = false;

    private Handler handler;
    private BusScraper scraper;
    private PowerManager.WakeLock wakeLock;
    private long startMs;
    private boolean down;
    private String routes;
    private int underMin;
    private int maxMin;

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        createChannels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            if (!running) {
                // 服務剛被喚起只為了停止，仍需先進入前景再結束，避免系統判定逾時
                goForeground(statusNotification("公車監控", "正在停止…"));
            }
            stopMonitor("公車監控已停止", Stops.name(Prefs.isDown(this)) + " 的每分鐘通知已關閉。");
            return START_NOT_STICKY;
        }

        down = Prefs.isDown(this);
        routes = Prefs.routes(this);
        underMin = Prefs.notifyUnderMin(this);
        maxMin = Prefs.maxRunMin(this);
        startMs = System.currentTimeMillis();

        goForeground(statusNotification("🚌 " + Stops.name(down), "正在讀取即時動態…"));
        running = true;

        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XingyiBus:monitor");
            wakeLock.setReferenceCounted(false);
        }
        long lockMs = (maxMin > 0 ? maxMin + 2 : 180) * 60_000L;
        wakeLock.acquire(lockMs);

        if (scraper == null) scraper = new BusScraper(this);
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_NOT_STICKY;
    }

    private void goForeground(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(ID_STATUS, n);
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long elapsed = System.currentTimeMillis() - startMs;
            if (maxMin > 0 && elapsed >= maxMin * 60_000L) {
                stopMonitor("公車監控自動結束",
                        Stops.name(down) + " 已達設定上限（" + maxMin + " 分鐘），已自動關閉。");
                return;
            }
            scraper.fetch(Stops.url(down), MonitorService.this::onResult);
            handler.postDelayed(this, INTERVAL_MS);
        }
    };

    private void onResult(StopResult r) {
        if (!running) return;
        String time = r.updateTime.isEmpty() ? nowHms() : r.updateTime;
        String title = "🚌 " + Stops.name(down) + "（" + time + "）";
        String body;
        boolean alert;
        if (r.error != null) {
            body = "讀取失敗：" + r.error;
            alert = false;
        } else {
            List<BusInfo> list = BusFormat.filterAndSort(r.buses, routes);
            body = BusFormat.lines(list, true);
            if (r.warning != null) body = r.warning + "\n" + body;
            alert = underMin <= 0 || BusFormat.anyWithin(list, underMin);
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(ID_STATUS, statusNotification(title, body));
        if (alert) nm.notify(ID_ALERT, alertNotification(title, body, true));
    }

    private void stopMonitor(String title, String message) {
        running = false;
        handler.removeCallbacks(tick);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(ID_ALERT, alertNotification(title, message, false));
        stopSelf();
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (scraper != null) {
            scraper.destroy();
            scraper = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ===== 通知 =====

    static void createChannels(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel status = new NotificationChannel(CH_STATUS, "監控狀態（靜音常駐）",
                NotificationManager.IMPORTANCE_LOW);
        status.setDescription("顯示最新一次查詢結果，每分鐘更新");
        NotificationChannel alert = new NotificationChannel(CH_ALERT, "到站提醒",
                NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("依設定每分鐘或有車即將到站時跳出提醒");
        nm.createNotificationChannel(status);
        nm.createNotificationChannel(alert);
    }

    private PendingIntent openAppIntent() {
        Intent i = new Intent(this, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Action stopAction() {
        Intent i = new Intent(this, MonitorService.class).setAction(ACTION_STOP);
        PendingIntent pi = PendingIntent.getService(this, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_bus), "停止通知", pi).build();
    }

    private Notification statusNotification(String title, String body) {
        return new Notification.Builder(this, CH_STATUS)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle(title)
                .setContentText(firstLine(body))
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openAppIntent())
                .addAction(stopAction())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .build();
    }

    private Notification alertNotification(String title, String body, boolean withStop) {
        Notification.Builder b = new Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle(title)
                .setContentText(firstLine(body))
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openAppIntent())
                .setAutoCancel(true)
                .setShowWhen(true);
        if (withStop) b.addAction(stopAction());
        return b.build();
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    private static String nowHms() {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Taipei"));
        return f.format(new Date());
    }
}
