package tw.xingyi.busmonitor;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 預約後的測試訊息：每分鐘送一則，送完指定次數就結束。
 * 用途是換手環之後，確認訊息真的送到新的那一支。正式通知開始或取消預約時會提早結束。
 */
public class TestService extends Service {
    private static final int ID_TEST_RUNNING = 5;
    private static final long INTERVAL_MS = 60_000L;

    private Handler handler;
    private ExecutorService executor;
    private PowerManager.WakeLock wakeLock;
    private int total;
    private int sent;

    @Override
    public void onCreate() {
        super.onCreate();
        MonitorService.createChannels(this);
        handler = new Handler(Looper.getMainLooper());
        executor = Executors.newSingleThreadExecutor();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        total = Prefs.testCount(this);
        sent = 0;
        goForeground();
        handler.removeCallbacksAndMessages(null);
        if (total <= 0) {
            finish();
            return START_NOT_STICKY;
        }
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "XingyiBus:test");
            wakeLock.setReferenceCounted(false);
        }
        wakeLock.acquire(total * INTERVAL_MS + 30_000L);
        handler.post(tick);
        return START_NOT_STICKY;
    }

    private void goForeground() {
        Notification n = new Notification.Builder(this, MonitorService.CH_STATS)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle("正在送測試訊息")
                .setContentText("每分鐘一則，共 " + total + " 則，送完會自動停止")
                .setContentIntent(MonitorService.openAppIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID_TEST_RUNNING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(ID_TEST_RUNNING, n);
        }
    }

    /** 預約已取消，或正式通知已經開始，就不必再測試。 */
    private boolean over() {
        return !Scheduler.isPending(this) || (MonitorService.running && !MonitorService.statsMode);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (over()) {
                finish();
                return;
            }
            executor.execute(() -> {
                Board b = BusApi.load();
                handler.post(() -> deliver(b));
            });
            if (sent + 1 < total) handler.postDelayed(this, INTERVAL_MS);
        }
    };

    private void deliver(Board b) {
        if (over()) {
            finish();
            return;
        }
        sent++;
        MonitorService.sendTest(this, MonitorService.testTitle(sent, total), b);
        if (sent >= total) finish();
    }

    private void finish() {
        handler.removeCallbacksAndMessages(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
