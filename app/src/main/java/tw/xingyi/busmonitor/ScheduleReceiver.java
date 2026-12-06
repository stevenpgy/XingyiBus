package tw.xingyi.busmonitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 處理通知上的「取消預約」按鈕。 */
public class ScheduleReceiver extends BroadcastReceiver {
    public static final String ACTION_CANCEL = "tw.xingyi.busmonitor.CANCEL_SCHEDULE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            Scheduler.cancel(context);
        }
    }
}
