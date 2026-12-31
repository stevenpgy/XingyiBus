package tw.xingyi.busmonitor;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** 背景定期檢查新版：先下載好並核對，再發一則通知。 */
public class UpdateJob extends JobService {
    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try {
                int n = Updater.check(this);
                if (n > 0) {
                    Updater.ensureDownloaded(this);
                    Updater.notifyOnce(this, n);
                }
            } catch (Exception ignored) {
                // 沒網路或 GitHub 暫時連不上，下次再查
            }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
