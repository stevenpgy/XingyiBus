package tw.xingyi.busmonitor;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** 更新畫面：準備好安裝檔後，直接叫出系統的安裝確認。 */
public class UpdateActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView text;
    private Button button;
    private boolean askedPermission;
    private boolean working;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setTitle("更新行義路公車");
        int p = (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 20,
                getResources().getDisplayMetrics());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p, p, p);
        text = new TextView(this);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        button = new Button(this);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        root.addView(text);
        root.addView(button);
        setContentView(root);
        next();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 從系統設定頁允許安裝後回來，直接接著做
        if (askedPermission && getPackageManager().canRequestPackageInstalls()) {
            askedPermission = false;
            next();
        }
    }

    private void show(String message, String label, Runnable action) {
        text.setText(message);
        button.setVisibility(label == null ? View.GONE : View.VISIBLE);
        button.setText(label);
        button.setOnClickListener(action == null ? null : v -> action.run());
    }

    private void next() {
        if (working) return;
        if (!getPackageManager().canRequestPackageInstalls()) {
            show("第一次更新，請允許「行義路公車」安裝應用程式。只要允許這一次。", "去允許", () -> {
                askedPermission = true;
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            });
            return;
        }
        if (MonitorService.running) {
            show(MonitorService.statsMode
                    ? "現在正在統計。更新會中斷，請先存檔並停止統計。"
                    : "現在正在通知。更新會中斷，請先停止通知，更新後再開始。", "停止並更新", () -> {
                startService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP));
                handler.postDelayed(this::next, 1000);
            });
            return;
        }
        working = true;
        show("正在準備新版…", null, null);
        new Thread(() -> {
            try {
                if (Updater.available(this) == 0 && Updater.check(this) == 0) {
                    handler.post(() -> {
                        working = false;
                        show("已經是最新版。", "關閉", this::finish);
                    });
                    return;
                }
                install(Updater.ensureDownloaded(this));
                handler.post(() -> {
                    working = false;
                    show("請在系統畫面按「安裝」。統計資料會保留，請不要先移除 App。", "再試一次", this::next);
                });
            } catch (Exception e) {
                handler.post(() -> {
                    working = false;
                    show("沒有成功：" + e.getMessage(), "再試一次", this::next);
                });
            }
        }).start();
    }

    private void install(File apk) throws Exception {
        PackageInstaller pi = getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(getPackageName());
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = s.openWrite("app", 0, apk.length())) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            // 系統要把結果填進這個 Intent，所以必須是可修改的；已指定只送給本 App 的接收器
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(this, 21, new Intent(this, UpdateReceiver.class)
                    .setAction(UpdateReceiver.ACTION_STATUS), flags).getIntentSender());
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
