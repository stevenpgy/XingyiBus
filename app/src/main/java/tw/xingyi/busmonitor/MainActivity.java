package tw.xingyi.busmonitor;

import android.Manifest;
import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TableLayout;
import android.widget.TableRow;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** 主畫面：同時看上山、下山的即時到站，並設定出門提醒。 */
public class MainActivity extends Activity {

    private static final long AUTO_REFRESH_MS = 30_000L;
    private static final int COLOR_LEAVE = 0xFFFFF3B0;
    private static final int COLOR_HEADER = 0xFFE3ECF8;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private TextView tvStatus;
    private TextView tvLeave;
    private TableLayout table;
    private EditText etRoutes;
    private EditText etLead;
    private EditText etRing;
    private EditText etMax;
    private CheckBox cbOnlyLeave;
    private CheckBox cbSchedule;
    private CheckBox cbStopNoBus;
    private RadioGroup rgMode;
    private RadioButton rbFull;
    private RadioButton rbCompact;
    private RadioButton rbUltra;
    private Button btnTime;
    private int scheduleMod;
    private Button btnToggle;
    private CheckBox cbDecrement;
    private EditText etDays;
    private TextView tvStatsTop;
    private TableLayout statsTable;
    private ArrivalTracker tracker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MonitorService.createChannels(this);
        tracker = ArrivalTracker.get(this);
        setContentView(buildUi());
        installLiveSave();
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

        root.addView(label("行義路溫泉區（舊站名行義路三）", 17, true));
        tvStatus = label("讀取中…", 13, false);
        root.addView(tvStatus);

        tvLeave = new TextView(this);
        tvLeave.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvLeave.setTypeface(Typeface.DEFAULT_BOLD);
        tvLeave.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvLeave.setVisibility(View.GONE);
        root.addView(tvLeave);

        table = new TableLayout(this);
        table.setStretchAllColumns(true);
        root.addView(table);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button btnRefresh = new Button(this);
        btnRefresh.setText("重新整理");
        btnRefresh.setOnClickListener(v -> refresh());
        Button btnUp = new Button(this);
        btnUp.setText("5284 上山");
        btnUp.setOnClickListener(v -> openWeb(false));
        Button btnDown = new Button(this);
        btnDown.setText("5284 下山");
        btnDown.setOnClickListener(v -> openWeb(true));
        row.addView(btnRefresh);
        row.addView(btnUp);
        row.addView(btnDown);
        root.addView(row);

        root.addView(label("最晚班次統計（下山）", 16, true));
        tvStatsTop = label("", 14, true);
        root.addView(tvStatsTop);
        statsTable = new TableLayout(this);
        statsTable.setStretchAllColumns(true);
        root.addView(statsTable);
        root.addView(label("統計天數（預設 7 天）", 13, false));
        etDays = input("7", true);
        etDays.setText(String.valueOf(Prefs.statDays(this)));
        root.addView(etDays);
        TextView statsNote = label("「每日最晚」只採計當天有看到「末班車已過」的日子；「開啟期間最晚」是每次通知"
                + "從開始到停止之間，各路線最後一次到站的時間。只有 App 運作時看到的車才會記錄。", 12, false);
        statsNote.setTextColor(0xFF666666);
        root.addView(statsNote);

        root.addView(label("預約開始時間", 16, true));
        cbSchedule = new CheckBox(this);
        cbSchedule.setText("按下按鈕後先不通知，等到預約時間才開始");
        cbSchedule.setChecked(Prefs.useSchedule(this));
        cbSchedule.setOnCheckedChangeListener((b, checked) -> {
            Prefs.saveUseSchedule(this, checked);
            updateToggle();
        });
        root.addView(cbSchedule);
        // 每次打開 App 預約時間都回到 21:00；若已有預約，顯示預約中的時間
        scheduleMod = Prefs.DEFAULT_SCHEDULE_MOD;
        if (Scheduler.isPending(this)) {
            java.util.Calendar pc = java.util.Calendar.getInstance();
            pc.setTimeInMillis(Prefs.scheduledAt(this));
            scheduleMod = pc.get(java.util.Calendar.HOUR_OF_DAY) * 60 + pc.get(java.util.Calendar.MINUTE);
        }
        btnTime = new Button(this);
        btnTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        btnTime.setOnClickListener(v -> pickTime());
        root.addView(btnTime);

        root.addView(label("提醒設定", 16, true));
        root.addView(label("優先路線（站牌上所有路線都會顯示，這些排在最前面，「該出發了」也只看這些）", 13, false));
        etRoutes = input(Prefs.DEFAULT_ROUTES, false);
        etRoutes.setText(Prefs.routes(this));
        root.addView(etRoutes);

        root.addView(label("出門走到站牌需要幾分鐘（下山預估在這之內就提醒出發）", 13, false));
        etLead = input("20", true);
        etLead.setText(String.valueOf(Prefs.leadMin(this)));
        root.addView(etLead);

        root.addView(label("每隔幾分鐘響鈴一次", 13, false));
        etRing = input("3", true);
        etRing.setText(String.valueOf(Prefs.ringEveryMin(this)));
        root.addView(etRing);

        cbDecrement = new CheckBox(this);
        cbDecrement.setText("開始通知後，每半小時響鈴間隔減 1 分鐘（最低 1 分鐘）");
        cbDecrement.setChecked(Prefs.ringDecrement(this));
        root.addView(cbDecrement);

        cbOnlyLeave = new CheckBox(this);
        cbOnlyLeave.setText("只在「該出發了」的時候才響鈴");
        cbOnlyLeave.setChecked(Prefs.onlyWhenLeave(this));
        root.addView(cbOnlyLeave);

        root.addView(label("通知內容模式", 13, false));
        rgMode = new RadioGroup(this);
        rbFull = new RadioButton(this);
        rbFull.setId(View.generateViewId());
        rbFull.setText("一般：每條路線一行，含「該出發了」");
        rbCompact = new RadioButton(this);
        rbCompact.setId(View.generateViewId());
        rbCompact.setText("精簡：508區(4:9); 536(12:16)，括號內為上山:下山");
        rbUltra = new RadioButton(this);
        rbUltra.setId(View.generateViewId());
        rbUltra.setText("超簡：508區(9); 536(16)，只顯示下山，不顯示「該出發了」");
        rgMode.addView(rbFull);
        rgMode.addView(rbCompact);
        rgMode.addView(rbUltra);
        int mode = Prefs.notifyMode(this);
        rgMode.check(mode == Prefs.MODE_FULL ? rbFull.getId()
                : mode == Prefs.MODE_COMPACT ? rbCompact.getId() : rbUltra.getId());
        root.addView(rgMode);

        cbStopNoBus = new CheckBox(this);
        cbStopNoBus.setText("站牌所有路線都沒有後續下山班次（全部 X）時自動停止");
        cbStopNoBus.setChecked(Prefs.stopWhenNoBus(this));
        root.addView(cbStopNoBus);

        root.addView(label("啟動後幾分鐘自動停止（0 代表不自動停止）", 13, false));
        etMax = input("0", true);
        etMax.setText(String.valueOf(Prefs.maxRunMin(this)));
        root.addView(etMax);

        btnToggle = new Button(this);
        btnToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnToggle.setOnClickListener(v -> toggleMonitor());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(btnToggle, lp);

        TextView note = label("說明：「下山」時間直接採用系統顯示的預估值。啟動後就算關掉 App，"
                + "通知列也會每分鐘更新。若通知延遲，請到「設定 > 應用程式 > 行義路公車 > 電池」"
                + "改為「不受限制」。資料來源：臺北市公車動態資訊系統（pda5284.gov.taipei）。", 12, false);
        note.setTextColor(0xFF666666);
        root.addView(note);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        return sv;
    }

    private void openWeb(boolean down) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BusApi.pageUrl(down))));
    }

    private TextView cell(String text, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setPadding(dp(8), dp(8), dp(8), dp(8));
        t.setGravity(Gravity.CENTER_VERTICAL);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        if (color != 0) t.setTextColor(color);
        return t;
    }

    private void render(Board b) {
        table.removeAllViews();
        if (b.error != null) {
            tvStatus.setText("讀取失敗");
            tvLeave.setVisibility(View.GONE);
            TableRow r = new TableRow(this);
            r.addView(cell(b.error, false, 0xFFB00020));
            table.addView(r);
            return;
        }
        tracker.observe(b, System.currentTimeMillis());
        renderStats();
        String ring = MonitorService.running && MonitorService.currentRingMin > 0
                ? "｜通知中，目前每 " + MonitorService.currentRingMin + " 分鐘響一次" : "";
        tvStatus.setText("更新時間 " + b.updateTime + "（每 30 秒自動更新）" + ring);

        String routes = etRoutes.getText().toString();
        int lead = parseInt(etLead, 20);
        Board.Row go = b.leaveNow(routes, lead);
        if (go != null) {
            tvLeave.setText("🏃 該出發了！" + go.route + " 下山約 " + go.down.text);
            tvLeave.setBackgroundColor(COLOR_LEAVE);
            tvLeave.setVisibility(View.VISIBLE);
        } else {
            tvLeave.setVisibility(View.GONE);
        }

        TableRow header = new TableRow(this);
        header.setBackgroundColor(COLOR_HEADER);
        header.addView(cell("路線", true, 0));
        header.addView(cell("上山", true, 0));
        header.addView(cell("下山", true, 0));
        table.addView(header);

        List<Board.Row> rows = b.orderedRows(routes);
        for (Board.Row r : rows) {
            int color = r.noMoreBus() ? 0xFF999999 : 0;
            TableRow tr = new TableRow(this);
            tr.addView(cell((r.target ? "★" : "") + r.route, r.target, color));
            tr.addView(cell(Eta.text(r.up), false, color));
            tr.addView(cell(Eta.text(r.down), r.target, color));
            boolean soon = r.target && r.down != null && r.down.active() && r.down.sec <= lead * 60;
            if (soon) tr.setBackgroundColor(COLOR_LEAVE);
            table.addView(tr);
        }
    }

    private void renderStats() {
        int days = Prefs.statDays(this);
        List<ArrivalTracker.Stat> list = tracker.stats(days, System.currentTimeMillis());
        statsTable.removeAllViews();
        if (list.isEmpty()) {
            tvStatsTop.setText("資料累積中：App 運作期間看到車子到站，就會開始記錄。");
            return;
        }
        ArrivalTracker.Stat top = list.get(0);
        if (top.dailyAvg() != null) {
            tvStatsTop.setText("過去 " + days + " 天，最晚通過的是 " + top.route + "，平均約 "
                    + ArrivalTracker.fmt(top.dailyAvg()));
        } else {
            tvStatsTop.setText("「每日最晚」還需要累積資料（要看到末班車已過才算一天）。");
        }
        TableRow header = new TableRow(this);
        header.setBackgroundColor(COLOR_HEADER);
        header.addView(cell("路線", true, 0));
        header.addView(cell("每日最晚", true, 0));
        header.addView(cell("開啟期間最晚", true, 0));
        statsTable.addView(header);
        for (ArrivalTracker.Stat st : list) {
            TableRow tr = new TableRow(this);
            tr.addView(cell(st.route, false, 0));
            tr.addView(cell(st.dailyAvg() == null ? "—"
                    : ArrivalTracker.fmt(st.dailyAvg()) + "（" + st.dailyN + "天）", false, 0));
            tr.addView(cell(st.sessAvg() == null ? "—"
                    : ArrivalTracker.fmt(st.sessAvg()) + "（" + st.sessN + "次）", false, 0));
            statsTable.addView(tr);
        }
    }

    private void watch(EditText e, Consumer<String> onChange) {
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                onChange.accept(s.toString().trim());
            }
        });
    }

    private static Integer toInt(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 每項設定一修改就立即儲存；通知執行中時，服務會馬上套用新設定。 */
    private void installLiveSave() {
        watch(etRing, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 1) Prefs.putInt(this, Prefs.K_RING, n);
        });
        watch(etLead, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 1) Prefs.putInt(this, Prefs.K_LEAD, n);
        });
        watch(etMax, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 0) Prefs.putInt(this, Prefs.K_MAX, n);
        });
        watch(etRoutes, v -> Prefs.putString(this, Prefs.K_ROUTES, v));
        watch(etDays, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 1) {
                Prefs.putInt(this, Prefs.K_STAT_DAYS, n);
                renderStats();
            }
        });
        cbDecrement.setOnCheckedChangeListener((b, c) -> Prefs.putBool(this, Prefs.K_DECREMENT, c));
        cbOnlyLeave.setOnCheckedChangeListener((b, c) -> Prefs.putBool(this, Prefs.K_ONLY_LEAVE, c));
        cbStopNoBus.setOnCheckedChangeListener((b, c) -> Prefs.putBool(this, Prefs.K_STOP_NO_BUS, c));
        rgMode.setOnCheckedChangeListener((g, id) -> Prefs.putInt(this, Prefs.K_MODE, selectedMode()));
    }

    private int parseInt(EditText e, int def) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }

    private int selectedMode() {
        if (rbFull.isChecked()) return Prefs.MODE_FULL;
        if (rbCompact.isChecked()) return Prefs.MODE_COMPACT;
        return Prefs.MODE_ULTRA;
    }

    private String hhmm(int mod) {
        return String.format(Locale.TAIWAN, "%02d:%02d", mod / 60, mod % 60);
    }

    private void pickTime() {
        new TimePickerDialog(this, (view, h, m) -> {
            scheduleMod = h * 60 + m;
            updateToggle();
        }, scheduleMod / 60, scheduleMod % 60, true).show();
    }

    private void toggleMonitor() {
        if (MonitorService.running) {
            startService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP));
            Toast.makeText(this, "已停止通知", Toast.LENGTH_SHORT).show();
        } else if (Scheduler.isPending(this)) {
            Scheduler.cancel(this);
            Toast.makeText(this, "已取消預約", Toast.LENGTH_SHORT).show();
        } else {
            Prefs.save(this, etRoutes.getText().toString(), parseInt(etLead, 20),
                    parseInt(etRing, 3), cbOnlyLeave.isChecked(), parseInt(etMax, 0),
                    selectedMode(), cbStopNoBus.isChecked());
            Prefs.saveUseSchedule(this, cbSchedule.isChecked());
            boolean past = Scheduler.isPast(scheduleMod / 60, scheduleMod % 60);
            if (cbSchedule.isChecked() && past) {
                startForegroundService(new Intent(this, MonitorService.class)
                        .setAction(MonitorService.ACTION_START));
                Toast.makeText(this, "今天 " + hhmm(scheduleMod) + " 已經過了，立即開始通知",
                        Toast.LENGTH_LONG).show();
            } else if (cbSchedule.isChecked()) {
                if (!Scheduler.canSchedule(this)) {
                    Toast.makeText(this, "請先允許「鬧鐘與提醒」權限，再按一次預約", Toast.LENGTH_LONG).show();
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:" + getPackageName())));
                    } catch (Exception ignored) {
                        // 部分手機沒有這個設定頁
                    }
                    return;
                }
                long at = Scheduler.schedule(this, scheduleMod / 60, scheduleMod % 60);
                Toast.makeText(this, "已預約，" + Scheduler.describe(at) + " 開始通知",
                        Toast.LENGTH_LONG).show();
            } else {
                startForegroundService(new Intent(this, MonitorService.class)
                        .setAction(MonitorService.ACTION_START));
                Toast.makeText(this, "已啟動，請查看通知列", Toast.LENGTH_SHORT).show();
            }
        }
        handler.postDelayed(this::updateToggle, 500);
    }

    private void updateToggle() {
        btnTime.setText("⏰ 預約時間 " + hhmm(scheduleMod) + "（點一下修改）");
        btnTime.setEnabled(cbSchedule.isChecked());
        if (MonitorService.running) {
            btnToggle.setText("■ 停止通知");
        } else if (Scheduler.isPending(this)) {
            btnToggle.setText("■ 取消預約（" + Scheduler.describe(Prefs.scheduledAt(this)) + "）");
        } else if (cbSchedule.isChecked() && Scheduler.isPast(scheduleMod / 60, scheduleMod % 60)) {
            btnToggle.setText("▶ 立即開始通知（今天 " + hhmm(scheduleMod) + " 已過）");
        } else if (cbSchedule.isChecked()) {
            btnToggle.setText("▶ 預約通知（今天 " + hhmm(scheduleMod) + " 開始）");
        } else {
            btnToggle.setText("▶ 立即開始通知");
        }
    }

    private void refresh() {
        executor.execute(() -> {
            Board b = BusApi.load();
            handler.post(() -> {
                if (!isFinishing() && !isDestroyed()) render(b);
            });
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
        renderStats();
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
        executor.shutdownNow();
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
