package tw.xingyi.busmonitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.app.Activity;
import java.lang.ref.WeakReference;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Set;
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
    /** 由畫面上的按鈕啟動（不是預約鬧鐘）：一開始先每分鐘響一次測試訊息。 */
    static final String EXTRA_TEST = "test";
    public static final String ACTION_STOP = "tw.xingyi.busmonitor.STOP";
    public static final String ACTION_BOARDED = "tw.xingyi.busmonitor.BOARDED";
    /** 統計模式：只在背景記錄到站時間，不發提醒、不響鈴。 */
    public static final String ACTION_START_STATS = "tw.xingyi.busmonitor.START_STATS";
    static final String CH_STATS = "stats";

    static final String CH_STATUS = "status2";
    static final String CH_ALERT = "alert2";
    private static final int ID_STATUS = 1;
    static final int ID_ALERT = 2;
    private static final long POLL_MS = 60_000L;
    private static final long WAKE_MS = 5 * 60_000L;

    public static volatile boolean running = false;
    /** 目前實際的響鈴間隔（分鐘），給主畫面顯示用。 */
    public static volatile int currentRingMin = 0;
    /** 目前是否處於密集通知（該出發了）狀態，給主畫面顯示用。 */
    public static volatile boolean denseActive = false;
    /** 目前執行的是統計模式（不通知）。 */
    public static volatile boolean statsMode = false;
    /** 統計模式本次已記錄的到站班次數。 */
    public static volatile int statsCount = 0;
    /** 主畫面；統計在最後一班車後自動結束時，用來一併關閉 App。 */
    public static volatile WeakReference<Activity> screen;
    private static final long DECREMENT_STEP_MS = 30 * 60_000L;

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
    private boolean decrement;
    /** 遞減的起算時間：開始通知時，或使用者修改間隔時重新起算。 */
    private long ringBaseMs;
    private ArrivalTracker tracker;
    private int downMod;
    private int bufferMin;
    private boolean dense;
    private int denseSec;
    private boolean boarded;
    private Board lastBoard;
    private long pollMs = POLL_MS;
    /** 立即開始通知時，前幾次響鈴當成測試訊息（每分鐘一則）。 */
    private int testTotal;
    private int testSent;

    /** 畫面上修改設定時立即套用，不必重新開始通知。 */
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener = (sp, key) -> {
        if (!running || key == null) return;
        switch (key) {
            case Prefs.K_RING:
            case Prefs.K_DECREMENT:
                ringEveryMin = Prefs.ringEveryMin(this);
                decrement = Prefs.ringDecrement(this);
                ringBaseMs = System.currentTimeMillis();
                currentRingMin = currentInterval(ringBaseMs);
                break;
            case Prefs.K_ROUTES:
            case Prefs.K_USE_PRIORITY:
                routes = Prefs.activeRoutes(this);
                break;
            case Prefs.K_LEAD:
                leadMin = Prefs.leadMin(this);
                break;
            case Prefs.K_ONLY_LEAVE:
                onlyLeave = Prefs.onlyWhenLeave(this);
                break;
            case Prefs.K_MAX:
                maxMin = Prefs.maxRunMin(this);
                break;
            case Prefs.K_MODE:
                mode = Prefs.notifyMode(this);
                break;
            case Prefs.K_STOP_NO_BUS:
                stopNoBus = Prefs.stopWhenNoBus(this);
                break;
            case Prefs.K_DOWN_MOD:
                downMod = Prefs.downMod(this);
                break;
            case Prefs.K_BUFFER:
                bufferMin = Prefs.bufferMin(this);
                break;
            case Prefs.K_DENSE:
                dense = Prefs.dense(this);
                break;
            case Prefs.K_DENSE_SEC:
                denseSec = Prefs.denseSec(this);
                break;
            case Prefs.K_BOARDED:
                boarded = Prefs.boarded(this);
                break;
            default:
                return;
        }
        // 任何設定變動都立即用最新一筆資料重繪通知，不必等下一次查詢
        if (lastBoard != null) render(lastBoard, false);
    };

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor();
        createChannels(this);
        tracker = ArrivalTracker.get(this);
        Prefs.sp(this).registerOnSharedPreferenceChangeListener(prefListener);
    }

    /** 實際響鈴間隔：開啟遞減時，每 30 分鐘減 1 分鐘，最低 1 分鐘。 */
    private int currentInterval(long now) {
        int base = Math.max(1, ringEveryMin);
        if (!decrement) return base;
        int steps = (int) ((now - ringBaseMs) / DECREMENT_STEP_MS);
        return Math.max(1, base - Math.max(0, steps));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        // 「上車了」與「開始統計」都切換成統計模式；通知執行中就直接切換，不中斷查詢
        if (ACTION_BOARDED.equals(action) || ACTION_START_STATS.equals(action)) {
            if (ACTION_BOARDED.equals(action)) Prefs.putBool(this, Prefs.K_BOARDED, true);
            if (running && statsMode) {
                // 用 startForegroundService 呼叫時，Android 要求每次都要再確認前景通知
                goForeground(statsNotification(nowHms() + "｜統計中",
                        "已記錄 " + tracker.sessionCount() + " 班到站，只記錄、不提醒"));
                return START_NOT_STICKY;
            }
            if (running) {
                switchToStats();
                return START_NOT_STICKY;
            }
            action = ACTION_START_STATS;
        }
        if (ACTION_STOP.equals(action)) {
            if (!running) goForeground(statusNotification("公車監控", "正在停止…"));
            if (statsMode) {
                stopMonitor("統計結束", statsSummary("已手動結束統計"));
            } else {
                stopMonitor("公車監控已停止", "行義路溫泉區的公車通知已關閉。");
            }
            return START_NOT_STICKY;
        }

        statsMode = ACTION_START_STATS.equals(action);
        statsCount = 0;
        // 一般通知由預約鬧鐘或手動啟動時清除預約紀錄；統計模式不影響預約
        if (!statsMode) Scheduler.clearState(this);
        // 正式通知開始，預約期間的測試訊息不必再送
        if (!statsMode) stopService(new Intent(this, TestService.class));
        testTotal = !statsMode && intent != null && intent.getBooleanExtra(EXTRA_TEST, false)
                ? Prefs.testCount(this) : 0;
        testSent = 0;
        routes = Prefs.activeRoutes(this);
        leadMin = Prefs.leadMin(this);
        ringEveryMin = Prefs.ringEveryMin(this);
        onlyLeave = Prefs.onlyWhenLeave(this);
        maxMin = Prefs.maxRunMin(this);
        mode = Prefs.notifyMode(this);
        stopNoBus = Prefs.stopWhenNoBus(this);
        noBusCount = 0;
        decrement = Prefs.ringDecrement(this);
        downMod = Prefs.downMod(this);
        bufferMin = Prefs.bufferMin(this);
        dense = Prefs.dense(this);
        denseSec = Prefs.denseSec(this);
        boarded = false;
        Prefs.putBool(this, Prefs.K_BOARDED, false);
        lastBoard = null;
        pollMs = POLL_MS;
        startMs = System.currentTimeMillis();
        ringBaseMs = startMs;
        currentRingMin = currentInterval(startMs);
        lastRingMs = 0;
        if (running) tracker.endSession();
        tracker.startSession(startMs);

        goForeground(statsMode
                ? statsNotification(nowHms() + "｜統計中", "正在讀取即時動態…")
                : statusNotification(nowHms(), "正在讀取即時動態…"));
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
            if (!statsMode && maxMin > 0 && System.currentTimeMillis() - startMs >= maxMin * 60_000L) {
                stopMonitor("公車監控自動結束", "已達設定上限（" + maxMin + " 分鐘），已自動關閉。");
                return;
            }
            if (wakeLock != null) wakeLock.acquire(WAKE_MS);
            executor.execute(() -> {
                Board b = BusApi.load();
                handler.post(() -> onBoard(b));
            });
            handler.postDelayed(this, pollMs);
        }
    };

    private void onBoard(Board b) {
        render(b, true);
    }

    /** 統計模式：只記錄，不提醒。所有路線都沒有後續班次（連續兩次確認）時自動結束。 */
    private void renderStats(Board b, boolean fromPoll) {
        statsCount = tracker.sessionCount();
        pollMs = POLL_MS;
        if (fromPoll && b.error == null) {
            noBusCount = b.allNoMoreBus(routes) ? noBusCount + 1 : 0;
            if (noBusCount >= 2) {
                autoFinishStats(statsSummary("站牌所有路線今天都已沒有下山班次，統計已自動存檔並結束"));
                return;
            }
        }
        String body = (b.error != null ? "讀取失敗：" + b.error + "\n" : "")
                + "已記錄 " + statsCount + " 班到站，只記錄、不提醒";
        getSystemService(NotificationManager.class)
                .notify(ID_STATUS, statsNotification(nowHms() + "｜統計中", body));
    }

    /** 從一般通知切換成統計模式：結束原本的開啟期間紀錄，改為只記錄、不提醒。 */
    private void switchToStats() {
        long now = System.currentTimeMillis();
        tracker.endSession();
        tracker.startSession(now);
        statsMode = true;
        testTotal = 0;
        statsCount = 0;
        noBusCount = 0;
        denseActive = false;
        pollMs = POLL_MS;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.cancel(ID_ALERT);
        goForeground(statsNotification(nowHms() + "｜統計中", "已開始統計：只記錄、不提醒"));
    }

    /** 最後一班車後自動結束統計：存檔、停止，並關閉 App 畫面。 */
    private void autoFinishStats(String message) {
        stopMonitor("統計結束", message);
        Activity a = screen != null ? screen.get() : null;
        if (a != null && !a.isFinishing()) a.finishAndRemoveTask();
    }

    private String statsSummary(String why) {
        int n = tracker.sessionCount();
        return why + "。本次共記錄 " + n + " 班到站，請打開 App 查看最晚班次與平均班距。";
    }

    /** 今天的預計下山時刻；若已過 12 小時以上（例如設 00:30），視為明天。 */
    private long downTarget(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, downMod / 60);
        c.set(Calendar.MINUTE, downMod % 60);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        long t = c.getTimeInMillis();
        if (now - t > 12 * 3_600_000L) t += 86_400_000L;
        return t;
    }

    private String modeText(Board b, Set<String> skip) {
        if (mode == Prefs.MODE_ULTRA) return b.ultra(routes, skip);
        if (mode == Prefs.MODE_COMPACT) return b.compact(routes, skip);
        return b.summary(routes, skip);
    }

    /**
     * 產生通知。fromPoll 為 true 代表剛查詢到的新資料：會記錄到站、判斷自動停止並依間隔響鈴；
     * 為 false 代表設定變動，只用最新一筆資料重繪內容，不響鈴。
     */
    private void render(Board b, boolean fromPoll) {
        if (!running) return;
        long now = System.currentTimeMillis();
        if (fromPoll) {
            // 先記錄到站，再判斷是否自動停止，確保最後一班與「末班車已過」都有記到
            tracker.observe(b, now);
            lastBoard = b;
        }
        if (statsMode) {
            renderStats(b, fromPoll);
            return;
        }
        // 通知開頭只顯示這則通知的傳送時間
        String title = nowHms();
        String body;
        boolean leave = false;
        boolean denseNow = false;
        if (b.error != null) {
            body = "讀取失敗：" + b.error;
        } else {
            if (fromPoll) {
                // 連續兩次查詢都確認全部路線沒有後續下山班次，才自動停止，避免資料偶發錯誤造成誤停
                noBusCount = b.allNoMoreBus(routes) ? noBusCount + 1 : 0;
                if (stopNoBus && noBusCount >= 2) {
                    stopMonitor("公車監控自動結束", "站牌所有路線今天都已沒有下山班次，已自動停止。\n" + b.ultra(routes));
                    return;
                }
            }
            // 密集通知：預計下山時間前後的範圍（下山時間 − 走路 − 緩衝 ～ 下山時間 + 緩衝）
            long target = downTarget(now);
            long wStart = target - (leadMin + bufferMin) * 60_000L;
            long wEnd = target + bufferMin * 60_000L;
            boolean near = dense && !boarded && now >= wStart - leadMin * 60_000L && now <= wEnd;
            pollMs = near ? denseSec * 1000L : POLL_MS;
            List<Board.Soon> soon = near ? b.arrivalsBetween(wStart, wEnd) : Collections.emptyList();
            // 從「範圍內最早一班到站時刻 − 走路時間」開始顯示「該出發了!!」
            denseNow = near && !soon.isEmpty() && now >= soon.get(0).at - leadMin * 60_000L;
            String rest = modeText(b, denseNow ? Board.routesOf(soon) : null);
            if (denseNow) {
                StringBuilder sb = new StringBuilder("該出發了!!");
                for (Board.Soon x : soon) sb.append('\n').append(x.line(now));
                if (!rest.isEmpty()) sb.append('\n').append(rest);
                body = sb.toString();
            } else {
                Board.Row go = b.leaveNow(routes, leadMin);
                leave = go != null;
                body = rest;
                // 一般與精簡模式保留原本的出發提示；超簡模式不顯示
                if (leave && mode != Prefs.MODE_ULTRA) {
                    body = "🏃 該出發了！" + go.route + " 下山約 " + go.down.text + "\n" + body;
                }
            }
        }
        denseActive = denseNow;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(ID_STATUS, statusNotification(title, body, denseNow));

        if (!fromPoll) return;
        // 密集通知只靜音更新內容；響鈴仍依原本的響鈴間隔
        boolean testing = testSent < testTotal;
        int interval = testing ? 1 : currentInterval(now);
        currentRingMin = interval;
        boolean due = now - lastRingMs >= interval * 60_000L - 5_000L;
        // 測試訊息是用來確認手環收得到，所以讀不到資料或還沒到出發時間也照送
        boolean allowed = testing || (b.error == null && (!onlyLeave || leave || denseNow));
        if (due && allowed) {
            lastRingMs = now;
            if (testing) title = testTitle(++testSent, testTotal);
            nm.notify(ID_ALERT, alertNotification(title, body, true));
        }
    }

    private void stopMonitor(String title, String message) {
        if (running) tracker.endSession();
        running = false;
        statsMode = false;
        denseActive = false;
        handler.removeCallbacks(tick);
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.notify(ID_ALERT, alertNotification(title, message, false));
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (running) tracker.endSession();
        running = false;
        currentRingMin = 0;
        denseActive = false;
        statsMode = false;
        Prefs.sp(this).unregisterOnSharedPreferenceChangeListener(prefListener);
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
        // 一般重要性但不出聲、不震動：通知不會被收進「靜音」區而只剩一行
        nm.deleteNotificationChannel("status");
        NotificationChannel status = new NotificationChannel(CH_STATUS, "公車即時狀態（不出聲）",
                NotificationManager.IMPORTANCE_DEFAULT);
        status.setSound(null, null);
        status.enableVibration(false);
        status.setShowBadge(false);
        status.setDescription("顯示上山、下山最新到站時間，每分鐘更新");
        NotificationChannel alert = new NotificationChannel(CH_ALERT, "響鈴提醒",
                NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("依設定的間隔，或該出發時響鈴提醒");
        nm.createNotificationChannel(status);
        nm.createNotificationChannel(alert);
        NotificationChannel stats = new NotificationChannel(CH_STATS, "統計模式（最低優先、不出聲）",
                NotificationManager.IMPORTANCE_MIN);
        stats.setDescription("統計模式在背景記錄到站時間時，Android 規定必須顯示的通知");
        stats.setSound(null, null);
        stats.enableVibration(false);
        stats.setShowBadge(false);
        nm.createNotificationChannel(stats);
        NotificationChannel update = new NotificationChannel(Updater.CH_UPDATE, "App 有新版",
                NotificationManager.IMPORTANCE_DEFAULT);
        update.setDescription("有新版時通知，點一下就能安裝");
        nm.createNotificationChannel(update);
    }

    private PendingIntent openAppIntent() {
        return openAppIntent(this);
    }

    static PendingIntent openAppIntent(Context c) {
        Intent i = new Intent(c, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification.Action stopAction() {
        Intent i = new Intent(this, MonitorService.class).setAction(ACTION_STOP);
        PendingIntent pi = PendingIntent.getService(this, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_bus), "停止通知", pi).build();
    }

    private Notification.Action boardedAction() {
        Intent i = new Intent(this, MonitorService.class).setAction(ACTION_BOARDED);
        PendingIntent pi = PendingIntent.getService(this, 2, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_bus), "上車了", pi).build();
    }

    private Notification statsNotification(String title, String body) {
        return new Notification.Builder(this, CH_STATS)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle(title)
                .setContentText(collapsed(body))
                .setContentIntent(openAppIntent())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_bus), "結束統計",
                        PendingIntent.getService(this, 1,
                                new Intent(this, MonitorService.class).setAction(ACTION_STOP),
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .build();
    }

    private Notification statusNotification(String title, String body) {
        return statusNotification(title, body, false);
    }

    private Notification statusNotification(String title, String body, boolean showBoarded) {
        Notification.Builder nb = new Notification.Builder(this, CH_STATUS);
        if (showBoarded) nb.addAction(boardedAction());
        return nb
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle(title)
                .setContentText(collapsed(body))
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openAppIntent())
                .addAction(stopAction())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .build();
    }

    private Notification alertNotification(String title, String body, boolean withStop) {
        Notification.Builder b = alertBuilder(this, title, body);
        if (withStop) b.addAction(stopAction());
        return b.build();
    }

    static String testTitle(int n, int total) {
        return "測試 " + n + "／" + total + "　" + nowHms();
    }

    /** 依目前的顯示模式產生通知內容。 */
    static String bodyText(Context c, Board b) {
        if (b.error != null) return "讀取失敗：" + b.error;
        String csv = Prefs.activeRoutes(c);
        int m = Prefs.notifyMode(c);
        return m == Prefs.MODE_ULTRA ? b.ultra(csv) : m == Prefs.MODE_COMPACT ? b.compact(csv) : b.summary(csv);
    }

    /** 送出一則測試訊息：和正式的響鈴提醒用同一個通知類別，手環收得到測試就收得到提醒。 */
    static void sendTest(Context c, String title, Board b) {
        c.getSystemService(NotificationManager.class)
                .notify(ID_ALERT, alertBuilder(c, title, bodyText(c, b)).build());
    }

    private static Notification.Builder alertBuilder(Context c, String title, String body) {
        return new Notification.Builder(c, CH_ALERT)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle(title)
                .setContentText(collapsed(body))
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openAppIntent(c))
                .setAutoCancel(true)
                .setShowWhen(true);
    }

    /** 收合時只有一行可顯示，把所有行接成一行，確保「該出發了!!」後面的班次也看得到。 */
    private static String collapsed(String s) {
        return s.replace("\n", "；").replace("!!；", "!! ");
    }

    private static String firstLine(String s) {
        int i = s.indexOf('\n');
        return i < 0 ? s : s.substring(0, i);
    }

    static String nowHms() {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.TAIWAN);
        f.setTimeZone(TimeZone.getTimeZone("Asia/Taipei"));
        return f.format(new Date());
    }
}
