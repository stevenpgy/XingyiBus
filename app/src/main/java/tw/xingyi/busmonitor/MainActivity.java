package tw.xingyi.busmonitor;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/** 主畫面：切換方向、看即時到站列表、設定並啟動每分鐘通知。 */
public class MainActivity extends Activity {

    private static final long AUTO_REFRESH_MS = 30_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BusScraper scraper;

    private RadioButton rbDown;
    private RadioButton rbUp;
    private TextView tvStatus;
    private TextView tvList;
    private EditText etRoutes;
    private EditText etUnder;
    private EditText etMax;
    private Button btnToggle;
    private boolean loading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MonitorService.createChannels(this);
        scraper = new BusScraper(this);
        setContentView(buildUi());
        askNotificationPermission();
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private TextView label(String text, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    private EditText input(String hint, boolean number) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        return e;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(24));

        root.addView(label("站牌方向", 16, true));
        RadioGroup rg = new RadioGroup(this);
        rbDown = new RadioButton(this);
        rbDown.setId(View.generateViewId());
        rbDown.setText("往山下（捷運石牌站、市區）");
        rbUp = new RadioButton(this);
        rbUp.setId(View.generateViewId());
        rbUp.setText("往山上（惇敘工商、陽明山）");
        rg.addView(rbDown);
        rg.addView(rbUp);
        boolean down = Prefs.isDown(this);
        rg.check(down ? rbDown.getId() : rbUp.getId());
        rg.setOnCheckedChangeListener((g, id) -> {
            Prefs.saveDirection(this, id == rbDown.getId());
            refresh();
        });
        root.addView(rg);

        tvStatus = label("", 14, false);
        root.addView(tvStatus);

        tvList = new TextView(this);
        tvList.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvList.setLineSpacing(dp(4), 1f);
        tvList.setPadding(dp(12), dp(12), dp(12), dp(12));
        tvList.setBackgroundColor(0xFFF1F5FB);
        tvList.setText("讀取中…");
        root.addView(tvList);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button btnRefresh = new Button(this);
        btnRefresh.setText("重新整理");
        btnRefresh.setOnClickListener(v -> refresh());
        Button btnWeb = new Button(this);
        btnWeb.setText("開啟 5284 網頁");
        btnWeb.setOnClickListener(v -> startActivity(
                new Intent(Intent.ACTION_VIEW, Uri.parse(Stops.url(rbDown.isChecked())))));
        row.addView(btnRefresh);
        row.addView(btnWeb);
        root.addView(row);

        root.addView(label("通知設定", 16, true));
        root.addView(label("指定路線（留空代表全部），例如：508, 612, 小8", 13, false));
        etRoutes = input("全部路線", false);
        etRoutes.setText(Prefs.routes(this));
        root.addView(etRoutes);

        root.addView(label("只在 N 分鐘內有車時才響鈴（0 代表每分鐘都響）", 13, false));
        etUnder = input("0", true);
        etUnder.setText(String.valueOf(Prefs.notifyUnderMin(this)));
        root.addView(etUnder);

        root.addView(label("啟動後幾分鐘自動停止（0 代表不自動停止）", 13, false));
        etMax = input("60", true);
        etMax.setText(String.valueOf(Prefs.maxRunMin(this)));
        root.addView(etMax);

        btnToggle = new Button(this);
        btnToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnToggle.setOnClickListener(v -> toggleMonitor());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(btnToggle, lp);

        TextView note = label("提示：啟動後即使關掉 App，通知列仍會每分鐘更新。"
                + "若通知延遲，請到「設定 > 應用程式 > 行義路公車 > 電池」改為「不受限制」。"
                + "資料來源：臺北市公車動態資訊系統（pda5284.gov.taipei）。", 12, false);
        note.setTextColor(0xFF666666);
        root.addView(note);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        return sv;
    }

    private int parseInt(EditText e, int def) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private void toggleMonitor() {
        if (MonitorService.running) {
            startService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP));
            Toast.makeText(this, "已停止每分鐘通知", Toast.LENGTH_SHORT).show();
            handler.postDelayed(this::updateToggle, 500);
        } else {
            Prefs.save(this, rbDown.isChecked(), etRoutes.getText().toString(),
                    parseInt(etUnder, 0), parseInt(etMax, 60));
            Intent i = new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_START);
            startForegroundService(i);
            Toast.makeText(this, "已啟動，請查看通知列", Toast.LENGTH_SHORT).show();
            handler.postDelayed(this::updateToggle, 500);
        }
    }

    private void updateToggle() {
        btnToggle.setText(MonitorService.running ? "■ 停止每分鐘通知" : "▶ 開始每分鐘通知");
    }

    private void refresh() {
        loading = true;
        final boolean down = rbDown.isChecked();
        tvStatus.setText("正在讀取 " + Stops.name(down) + "…");
        scraper.fetch(Stops.url(down), r -> {
            loading = false;
            if (isFinishing()) return;
            if (r.error != null) {
                tvStatus.setText("讀取失敗");
                tvList.setText(r.error);
                return;
            }
            String t = r.updateTime.isEmpty() ? "" : "（更新時間 " + r.updateTime + "）";
            tvStatus.setText(Stops.name(down) + t);
            List<BusInfo> list = BusFormat.filterAndSort(r.buses, etRoutes.getText().toString());
            String text = BusFormat.lines(list, false);
            if (r.warning != null) text = r.warning + "\n" + text;
            tvList.setText(text);
        });
    }

    private final Runnable autoRefresh = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, AUTO_REFRESH_MS);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        updateToggle();
        handler.removeCallbacks(autoRefresh);
        handler.post(autoRefresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(autoRefresh);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (scraper != null) scraper.destroy();
        super.onDestroy();
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }
}
