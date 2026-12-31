package tw.xingyi.busmonitor;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;

import java.util.Calendar;
import java.util.Locale;

/**
 * 預約開始通知：用系統鬧鐘（setAlarmClock）在指定時間啟動監控服務。
 * 系統鬧鐘在省電模式下也會準時觸發，並允許從背景啟動前景服務。
 */
public final class Scheduler {
    static final int ID_SCHEDULED = 3;
    private static final int RC_START = 10;
    private static final int RC_CANCEL = 11;

    private Scheduler() {
    }

    /** 計算今天的預約時間。一律排在當天，不會自動延到隔天。 */
    public static long todayAt(int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    public static boolean canSchedule(Context ctx) {
        if (Build.VERSION.SDK_INT < 31) return true;
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        return am.canScheduleExactAlarms();
    }

    private static PendingIntent startIntent(Context ctx) {
        Intent i = new Intent(ctx, MonitorService.class).setAction(MonitorService.ACTION_START);
        return PendingIntent.getForegroundService(ctx, RC_START, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent openAppIntent(Context ctx) {
        Intent i = new Intent(ctx, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(ctx, RC_START, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 今天的這個時間是否已經過了（含 5 秒緩衝）。 */
    public static boolean isPast(int hour, int minute) {
        return todayAt(hour, minute) <= System.currentTimeMillis() + 5_000L;
    }

    /** 設定今天的預約，回傳實際觸發時間（毫秒）。呼叫前請先用 isPast 檢查。 */
    public static long schedule(Context ctx, int hour, int minute) {
        long at = todayAt(hour, minute);
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, openAppIntent(ctx)), startIntent(ctx));
        Prefs.setScheduledAt(ctx, at);
        showScheduledNotification(ctx, at);
        return at;
    }

    /** App 更新後，把還沒觸發的預約重新交給系統鬧鐘。 */
    static void restore(Context ctx) {
        long at = Prefs.scheduledAt(ctx);
        if (at <= System.currentTimeMillis() || !canSchedule(ctx)) return;
        ctx.getSystemService(AlarmManager.class)
                .setAlarmClock(new AlarmManager.AlarmClockInfo(at, openAppIntent(ctx)), startIntent(ctx));
        showScheduledNotification(ctx, at);
    }

    public static void cancel(Context ctx) {
        ctx.stopService(new Intent(ctx, TestService.class));
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        am.cancel(startIntent(ctx));
        clearState(ctx);
    }

    /** 預約已觸發或取消時清除紀錄與提示通知。 */
    static void clearState(Context ctx) {
        Prefs.setScheduledAt(ctx, 0);
        ctx.getSystemService(NotificationManager.class).cancel(ID_SCHEDULED);
    }

    /** 是否還有尚未觸發的預約。 */
    public static boolean isPending(Context ctx) {
        long at = Prefs.scheduledAt(ctx);
        return at > System.currentTimeMillis() - 60_000L;
    }

    public static String describe(long at) {
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        String day = c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) ? "今天" : "明天";
        return String.format(Locale.TAIWAN, "%s %02d:%02d", day,
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
    }

    private static void showScheduledNotification(Context ctx, long at) {
        Intent cancel = new Intent(ctx, ScheduleReceiver.class).setAction(ScheduleReceiver.ACTION_CANCEL);
        PendingIntent cancelPi = PendingIntent.getBroadcast(ctx, RC_CANCEL, cancel,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(ctx, MonitorService.CH_STATUS)
                .setSmallIcon(R.drawable.ic_bus)
                .setContentTitle("⏰ 已預約公車通知")
                .setContentText(describe(at) + " 開始每分鐘查詢行義路溫泉區")
                .setContentIntent(openAppIntent(ctx))
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(ctx, R.drawable.ic_bus), "取消預約", cancelPi).build())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        ctx.getSystemService(NotificationManager.class).notify(ID_SCHEDULED, n);
    }
}
