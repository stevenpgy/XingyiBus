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
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 前景服務：每分鐘同時讀取上山、下山兩個站牌，更新常駐通知，
 * 並依設定的間隔響鈴。下山預估時間落在出門所需時間內時，標示「該出發了」。
 */
public class MonitorService extends Service {

    public static final String ACTION_START = "tw.xingyi.busmonitor.START";
    public static final String ACTION_STOP = "tw.xingyi.busmonitor.STOP";

    static final String CH_STATUS = "status";
    private static final String CH_ALERT = "alert2";
    private static final int ID_STATUS = 1;
    private static final int ID_ALERT = 2;
    private static final long POLL_MS = 60_000L;
    private static final long WAKE_MS = 5 * 60_000L;

    public static volatile boolean running = false;

    private Handler handler;
    private ExecutorService executor;
    private PowerManager.WakeLock wakeLock;
    private long startMs;
    private long lastRingMs;
    private String routes;
    private int leadMin;
    private int ringEveryMin;
    private boolean onlyLeave;
    private int maxMin;
    private int mode;
    private boolean stopNoBus;
    private int noBusCount;

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor();
        createChannels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            if (!running) goForeground(statusNotification("公車監控", "正在停止…"));
            stopMonitor("公車監控已停止", "行義路溫泉區的公車通知已關閉。");
            return START_NOT_STICKY;
        }

        // 由預約鬧鐘或手動啟動，都清除預約紀錄
        Scheduler.clearState(this);
        routes = Prefs.routes(this);
        leadMin = Prefs.leadMin(this);
        ringEveryMin = Prefs.ringEveryMin(this);
        onlyLeave = Prefs.onlyWhenLeave(this);
        maxMin = Prefs.maxRunMin(this);
        mode = Prefs.notifyMode(this);
        stopNoBus = Prefs.stopWhenNoBus(this);
        noBusCount = 0;
        startMs = System.currentTimeMillis();
        lastRingMs = 0;

        goForeground(statusNotification("🚌 行義路溫泉區", "正在讀取即時動態…"));
        running = true;

        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XingyiBus:monitor");
            wakeLock.setReferenceCounted(false);
        }
        // 每次查詢都重新延長喚醒鎖，不論自動停止設多久（含 0 永不停止）都能持續運作
        wakeLock.acquire(WAKE_MS);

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
            if (maxMin > 0 && System.currentTimeMillis() - startMs >= maxMin * 60_000L) {
                stopMonitor("公車監控自動結束", "已達設定上限（" + maxMin + " 分鐘），已自動關閉。");
                return;
            }
            if (wakeLock != null) wakeLock.acquire(WAKE_MS);
            executor.execute(() -> {
                Board b = BusApi.load();
                handler.post(() -> onBoard(b));
            });
            handler.postDelayed(this, POLL_MS);
        }
    };

    private void onBoard(Board b) {
        if (!running) return;
        String time = b.updateTime.isEmpty() ? nowHms() : b.updateTime;
        String title;
        String body;
        boolean leave = false;
        if (b.error != null) {
            title = "🚌 行義路溫泉區（" + time + "）";
            body = "讀取失敗：" + b.error;
        } else {
            // 連續兩次查詢都確認監控路線全部沒有後續下山班次，才自動停止，避免資料偶發錯誤造成誤停
            noBusCount = b.allNoMoreBus(routes) ? noBusCount + 1 : 0;
            if (stopNoBus && noBusCount >= 2) {
                stopMonitor("公車監控自動結束", "站牌所有路線今天都已沒有下山班次，已自動停止。\n" + b.ultra(routes));
                return;
            }
            Board.Row go = b.leaveNow(routes, leadMin);
            leave = go != null;
            // 超簡模式不顯示「該出發了」的訊息（響鈴規則不變）
            title = leave && mode != Prefs.MODE_ULTRA
                    ? "🏃 該出發了！" + go.route + " 下山約 " + go.down.text + "（" + time + "）"
                    : "🚌 行義路溫泉區（" + time + "）";
            if (mode == Prefs.MODE_ULTRA) body = b.ultra(routes);
            else if (mode == Prefs.MODE_COMPACT) body = b.compact(routes);
            else body = b.summary(routes);
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(ID_STATUS, statusNotification(title, body));

        long now = System.currentTimeMillis();
        boolean due = now - lastRingMs >= ringEveryMin * 60_000L - 5_000L;
        boolean allowed = b.error == null && (!onlyLeave || leave);
        if (due && allowed) {
            lastRingMs = now;
            nm.notify(ID_ALERT, alertNotification(title, body, true));
        }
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
        executor.shutdownNow();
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
        status.setDescription("顯示上山、下山最新到站時間，每分鐘更新");
        NotificationChannel alert = new NotificationChannel(CH_ALERT, "響鈴提醒",
                NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("依設定的間隔，或該出發時響鈴提醒");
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
