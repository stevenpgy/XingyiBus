package tw.xingyi.busmonitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** 接收安裝結果，以及 App 更新完成後的收尾。 */
public class UpdateReceiver extends BroadcastReceiver {
    static final String ACTION_STATUS = "tw.xingyi.busmonitor.INSTALL_STATUS";

    @Override
    public void onReceive(Context c, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) {
            Updater.clearAfterUpdate(c);
            Scheduler.restore(c);
            Updater.scheduleJob(c);
            return;
        }
        if (!ACTION_STATUS.equals(intent.getAction())) return;
        int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent ask = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (ask != null) c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (st == PackageInstaller.STATUS_FAILURE_ABORTED) {
            Toast.makeText(c, "已取消更新", Toast.LENGTH_SHORT).show();
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(c, "更新沒有成功，請不要移除 App，統計資料才會保留。原因："
                    + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), Toast.LENGTH_LONG).show();
        }
    }
}
