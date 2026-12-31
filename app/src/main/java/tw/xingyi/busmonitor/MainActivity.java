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
    private Button btnTest;
    private Button btnUpdate;
    private Button btnCheck;
    private EditText etTest;
    private CheckBox cbPriority;
    private final ExecutorService slow = Executors.newSingleThreadExecutor();
    private CheckBox cbDecrement;
    private Button btnBoarded;
    private Button btnStats;
    private Button btnStatsStop;
    private Button btnDownTime;
    private CheckBox cbDense;
    private EditText etBuffer;
    private EditText etDenseSec;
    private EditText etDays;
    private TextView tvStatsTop;
    private TableLayout statsTable;
    private TextView tvStatsHeadA;
    private TextView tvStatsTopB;
    private TextView tvStatsHeadB;
    private TableLayout statsTableB;
    private ArrivalTracker tracker;
    private Board lastBoard;
    /** 是否為真正重新打開 App（不是旋轉螢幕造成的畫面重建）。 */
    private boolean freshOpen;
    private Bundle saved;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MonitorService.createChannels(this);
        tracker = ArrivalTracker.get(this);
        freshOpen = savedInstanceState == null;
        MonitorService.screen = new java.lang.ref.WeakReference<>(this);
        saved = savedInstanceState;
        setContentView(buildUi());
        installLiveSave();
        askNotificationPermission();
        Updater.scheduleJob(this);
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

    private View section(LinearLayout root, String title) {
        TextView t = label(title, 16, true);
        root.addView(t);
        return t;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(24));

        root.addView(label("行義路溫泉區（舊站名行義路三）", 17, true));
        tvStatus = label("讀取中…", 13, false);
        root.addView(tvStatus);

        btnUpdate = new Button(this);
        btnUpdate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnUpdate.setOnClickListener(v -> startActivity(new Intent(this, UpdateActivity.class)));
        btnUpdate.setVisibility(View.GONE);
        root.addView(btnUpdate);

        // ===== 即時到站 =====
        section(root, "即時到站");
        tvLeave = new TextView(this);
        tvLeave.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvLeave.setTypeface(Typeface.DEFAULT_BOLD);
        tvLeave.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvLeave.setVisibility(View.GONE);
        root.addView(tvLeave);
        table = new TableLayout(this);
        table.setStretchAllColumns(true);
        root.addView(table);

        // ===== 操作按鈕 =====
        LinearLayout.LayoutParams full = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        // 由上到下照實際操作的順序：先設時間、按預約、送測試、上車、統計；少按的放最下面
        // cbSchedule 要先建立，下面的按鈕文字會用到；實際位置在「預約」設定區
        cbSchedule = new CheckBox(this);
        cbSchedule.setText("按下按鈕後先不通知，等到預約時間才開始");
        cbSchedule.setChecked(Prefs.useSchedule(this));
        cbSchedule.setOnCheckedChangeListener((b, checked) -> {
            Prefs.saveUseSchedule(this, checked);
            updateToggle();
        });
        // 每次打開 App 預約時間都回到 21:00；若已有預約，顯示預約中的時間
        scheduleMod = !freshOpen && saved != null
                ? saved.getInt("scheduleMod", Prefs.DEFAULT_SCHEDULE_MOD) : Prefs.DEFAULT_SCHEDULE_MOD;
        if (Scheduler.isPending(this)) {
            java.util.Calendar pc = java.util.Calendar.getInstance();
            pc.setTimeInMillis(Prefs.scheduledAt(this));
            scheduleMod = pc.get(java.util.Calendar.HOUR_OF_DAY) * 60 + pc.get(java.util.Calendar.MINUTE);
        }
        btnTime = new Button(this);
        btnTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnTime.setOnClickListener(v -> pickTime());
        root.addView(btnTime, full);

        // 每次打開 App 預計下山時間都回到 22:30；通知執行中或已經預約時保留使用者設的時間
        if (freshOpen && !MonitorService.running && !Scheduler.isPending(this)) {
            Prefs.putInt(this, Prefs.K_DOWN_MOD, Prefs.DEFAULT_DOWN_MOD);
        }
        btnDownTime = new Button(this);
        btnDownTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnDownTime.setOnClickListener(v -> pickDownTime());
        root.addView(btnDownTime, full);

        btnToggle = new Button(this);
        btnToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnToggle.setOnClickListener(v -> toggleMonitor());
        root.addView(btnToggle, full);

        btnTest = new Button(this);
        btnTest.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnTest.setText("⌚ 送測試訊息（確認手環收得到）");
        btnTest.setOnClickListener(v -> sendTestNow());
        root.addView(btnTest, full);

        btnBoarded = new Button(this);
        btnBoarded.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        btnBoarded.setText("🚍 上車了（停止提醒，自動開始統計）");
        btnBoarded.setOnClickListener(v -> {
            // 上車了：停止一般通知，自動開始統計模式
            Prefs.putString(this, Prefs.K_ROUTES, etRoutes.getText().toString());
            startForegroundService(new Intent(this, MonitorService.class)
                    .setAction(MonitorService.ACTION_BOARDED));
            Toast.makeText(this, "已上車，自動開始統計（不再提醒）", Toast.LENGTH_SHORT).show();
            handler.postDelayed(this::updateToggle, 500);
        });
        root.addView(btnBoarded, full);

        LinearLayout statsRow = new LinearLayout(this);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        btnStats = new Button(this);
        btnStats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btnStats.setOnClickListener(v -> startStats());
        btnStatsStop = new Button(this);
        btnStatsStop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btnStatsStop.setText("■ 停止統計");
        btnStatsStop.setOnClickListener(v -> stopStats());
        statsRow.addView(btnStats, half);
        statsRow.addView(btnStatsStop, half);
        root.addView(statsRow, full);

        // ===== 預約 =====
        section(root, "預約");
        root.addView(cbSchedule);
        root.addView(label("按下按鈕後，每分鐘送一則測試訊息，共幾次（0 代表不送）", 13, false));
        etTest = input("5", true);
        etTest.setText(String.valueOf(Prefs.testCount(this)));
        root.addView(etTest);

        // ===== 密集通知 =====
        section(root, "密集通知（該出發了!!）");
        cbDense = new CheckBox(this);
        cbDense.setText("預計下山時間前後有車到站時，每隔幾秒更新一次「該出發了!!」（不響鈴）");
        cbDense.setChecked(Prefs.dense(this));
        root.addView(cbDense);
        root.addView(label("走到站牌需要幾分鐘", 13, false));
        etLead = input("20", true);
        etLead.setText(String.valueOf(Prefs.leadMin(this)));
        root.addView(etLead);
        root.addView(label("緩衝時間（分鐘）", 13, false));
        etBuffer = input("10", true);
        etBuffer.setText(String.valueOf(Prefs.bufferMin(this)));
        root.addView(etBuffer);
        root.addView(label("即時通知間隔（秒，最少 10 秒）", 13, false));
        etDenseSec = input("30", true);
        etDenseSec.setText(String.valueOf(Prefs.denseSec(this)));
        root.addView(etDenseSec);

        // ===== 響鈴 =====
        section(root, "響鈴");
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

        // ===== 顯示 =====
        section(root, "通知內容");
        rgMode = new RadioGroup(this);
        rbFull = new RadioButton(this);
        rbFull.setId(View.generateViewId());
        rbFull.setText("一般：每條路線一行");
        rbCompact = new RadioButton(this);
        rbCompact.setId(View.generateViewId());
        rbCompact.setText("精簡：508區(4:9); 536(12:16)，括號內為上山:下山");
        rbUltra = new RadioButton(this);
        rbUltra.setId(View.generateViewId());
        rbUltra.setText("超簡：508區(9); 536(16)，只顯示下山");
        rgMode.addView(rbFull);
        rgMode.addView(rbCompact);
        rgMode.addView(rbUltra);
        int mode = Prefs.notifyMode(this);
        rgMode.check(mode == Prefs.MODE_FULL ? rbFull.getId()
                : mode == Prefs.MODE_COMPACT ? rbCompact.getId() : rbUltra.getId());
        root.addView(rgMode);
        cbPriority = new CheckBox(this);
        cbPriority.setText("優先路線排前面（不勾時，所有路線一起依下山時間排，最快的在最前面）");
        cbPriority.setChecked(Prefs.usePriority(this));
        root.addView(cbPriority);
        root.addView(label("優先路線（上面有勾才會用到）", 13, false));
        etRoutes = input(Prefs.DEFAULT_ROUTES, false);
        etRoutes.setText(Prefs.routes(this));
        root.addView(etRoutes);

        // ===== 停止 =====
        section(root, "自動停止");
        cbStopNoBus = new CheckBox(this);
        cbStopNoBus.setText("站牌所有路線都沒有後續下山班次（全部 X）時自動停止");
        cbStopNoBus.setChecked(Prefs.stopWhenNoBus(this));
        root.addView(cbStopNoBus);
        root.addView(label("啟動後幾分鐘自動停止（0 代表不自動停止）", 13, false));
        etMax = input("0", true);
        etMax.setText(String.valueOf(Prefs.maxRunMin(this)));
        root.addView(etMax);

        // ===== 最下方：班次統計 =====
        section(root, "最晚班次統計（下山）");
        // 兩組統計：今天是哪一類就排在上面
        tvStatsHeadA = label("", 15, true);
        root.addView(tvStatsHeadA);
        tvStatsTop = label("", 14, false);
        root.addView(tvStatsTop);
        statsTable = new TableLayout(this);
        statsTable.setStretchAllColumns(true);
        root.addView(statsTable);
        tvStatsHeadB = label("", 15, true);
        root.addView(tvStatsHeadB);
        tvStatsTopB = label("", 14, false);
        root.addView(tvStatsTopB);
        statsTableB = new TableLayout(this);
        statsTableB.setStretchAllColumns(true);
        root.addView(statsTableB);
        root.addView(label("統計天數（平常日、假日各取最近幾天，預設 7 天）", 13, false));
        etDays = input("7", true);
        etDays.setText(String.valueOf(Prefs.statDays(this)));
        root.addView(etDays);
        TextView statsNote = label("「每日最晚」只採計當天有看到「末班車已過」的日子；「開啟期間最晚」是每次通知"
                + "從開始到停止之間，各路線最後一次到站的時間；「平均班距」是同一路線前後兩班車實際到站的間隔，"
                + "只採計 App 在兩班之間持續查詢的情況。只有 App 運作時看到的車才會記錄。", 12, false);
        statsNote.setTextColor(0xFF666666);
        root.addView(statsNote);

        // ===== 最下方：少用的按鈕 =====
        section(root, "其他");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button btnRefresh = new Button(this);
        btnRefresh.setText("重新整理");
        btnRefresh.setOnClickListener(v -> refresh());
        Button btnUp = new Button(this);
        btnUp.setText("5284 上山");
        btnUp.setOnClickListener(v -> openWeb(false));
        Button btnDownWeb = new Button(this);
        btnDownWeb.setText("5284 下山");
        btnDownWeb.setOnClickListener(v -> openWeb(true));
        row.addView(btnRefresh);
        row.addView(btnUp);
        row.addView(btnDownWeb);
        root.addView(row);
        btnCheck = new Button(this);
        btnCheck.setText("檢查新版（目前 v1.0." + Updater.installedCode(this) + "）");
        btnCheck.setOnClickListener(v -> checkUpdate(true));
        root.addView(btnCheck, full);

        TextView note = label("說明：「下山」時間採用系統顯示的預估值。所有設定修改後會立即套用到通知。"
                + "若通知延遲，請到「設定 > 應用程式 > 行義路公車 > 電池」改為「不受限制」。"
                + "資料來源：臺北市公車動態資訊系統（pda5284.gov.taipei）。", 12, false);
        note.setTextColor(0xFF666666);
        root.addView(note);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        return sv;
    }

    private void openWeb(boolean down) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(BusApi.pageUrl(down))));
    }

    /** 統計表用較小的字，四欄才放得下。 */
    private TextView scell(String text, boolean bold, int color) {
        TextView t = cell(text, bold, color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setPadding(dp(4), dp(6), dp(4), dp(6));
        return t;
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
                ? "｜通知中，目前每 " + MonitorService.currentRingMin + " 分鐘響一次"
                + (MonitorService.denseActive ? "｜密集通知中" : "") : "";
        if (MonitorService.running && MonitorService.statsMode) {
            ring = "｜統計中，已記錄 " + MonitorService.statsCount + " 班";
        }
        updateToggle();
        tvStatus.setText("更新時間 " + b.updateTime + "（每 30 秒自動更新）" + ring);

        lastBoard = b;
        boolean priority = Prefs.usePriority(this);
        String routes = Prefs.activeRoutes(this);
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
            tr.addView(cell((priority && r.target ? "★" : "") + r.route, priority && r.target, color));
            tr.addView(cell(Eta.text(r.up), false, color));
            tr.addView(cell(Eta.text(r.down), !priority || r.target, color));
            boolean soon = r.target && r.down != null && r.down.active() && r.down.sec <= lead * 60;
            if (soon) tr.setBackgroundColor(COLOR_LEAVE);
            table.addView(tr);
        }
    }

    private void renderStats() {
        long now = System.currentTimeMillis();
        boolean weekendToday = ArrivalTracker.todayIsWeekend(now);
        // 今天的類型排在上面
        renderStatsGroup(weekendToday, tvStatsHeadA, tvStatsTop, statsTable, now);
        renderStatsGroup(!weekendToday, tvStatsHeadB, tvStatsTopB, statsTableB, now);
    }

    private void renderStatsGroup(boolean weekend, TextView head, TextView tvTop, TableLayout tbl, long now) {
        int days = Prefs.statDays(this);
        head.setText(weekend ? "▍假日（週六、週日）" : "▍平常日（週一～週五）");
        List<ArrivalTracker.Stat> list = tracker.stats(days, now, weekend);
        tbl.removeAllViews();
        if (list.isEmpty()) {
            tvTop.setText("資料累積中：App 運作期間看到車子到站，就會開始記錄。");
            return;
        }
        ArrivalTracker.Stat top = list.get(0);
        if (top.dailyAvg() != null) {
            tvTop.setText("最近 " + days + " 個" + (weekend ? "假日" : "平常日") + "，最晚通過的是 " + top.route + "，平均約 "
                    + ArrivalTracker.fmt(top.dailyAvg()));
        } else {
            tvTop.setText("「每日最晚」還需要累積資料（要看到末班車已過才算一天）。");
        }
        TableRow header = new TableRow(this);
        header.setBackgroundColor(COLOR_HEADER);
        header.addView(scell("路線", true, 0));
        header.addView(scell("每日最晚", true, 0));
        header.addView(scell("開啟期間最晚", true, 0));
        header.addView(scell("平均班距", true, 0));
        tbl.addView(header);
        for (ArrivalTracker.Stat st : list) {
            TableRow tr = new TableRow(this);
            tr.addView(scell(st.route, false, 0));
            tr.addView(scell(st.dailyAvg() == null ? "—"
                    : ArrivalTracker.fmt(st.dailyAvg()) + "（" + st.dailyN + "天）", false, 0));
            tr.addView(scell(st.sessAvg() == null ? "—"
                    : ArrivalTracker.fmt(st.sessAvg()) + "（" + st.sessN + "次）", false, 0));
            tr.addView(scell(st.headwayMin() == null ? "—"
                    : st.headwayMin() + "分（" + st.hwN + "筆）", false, 0));
            tbl.addView(tr);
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
        watch(etRoutes, v -> {
            Prefs.putString(this, Prefs.K_ROUTES, v);
            if (Prefs.usePriority(this) && lastBoard != null) render(lastBoard);
        });
        cbPriority.setOnCheckedChangeListener((b, c) -> {
            Prefs.putBool(this, Prefs.K_USE_PRIORITY, c);
            if (lastBoard != null) render(lastBoard);
        });
        watch(etTest, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 0) Prefs.putInt(this, Prefs.K_TEST_COUNT, Math.min(n, Prefs.MAX_TEST_COUNT));
        });
        watch(etBuffer, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 0) Prefs.putInt(this, Prefs.K_BUFFER, n);
        });
        watch(etDenseSec, v -> {
            Integer n = toInt(v);
            if (n != null && n >= 10) Prefs.putInt(this, Prefs.K_DENSE_SEC, n);
        });
        cbDense.setOnCheckedChangeListener((b, c) -> Prefs.putBool(this, Prefs.K_DENSE, c));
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

    /** 開始統計：隨時都可以開始；一般通知執行中時，會直接切換成統計模式。 */
    private void startStats() {
        if (MonitorService.running && MonitorService.statsMode) return;
        Prefs.putString(this, Prefs.K_ROUTES, etRoutes.getText().toString());
        startForegroundService(new Intent(this, MonitorService.class)
                .setAction(MonitorService.ACTION_START_STATS));
        Toast.makeText(this, "開始統計：只記錄到站時間，不會提醒", Toast.LENGTH_LONG).show();
        handler.postDelayed(this::updateToggle, 500);
    }

    /** 停止統計：存檔並結束統計，App 畫面保留。 */
    private void stopStats() {
        if (!(MonitorService.running && MonitorService.statsMode)) return;
        startService(new Intent(this, MonitorService.class).setAction(MonitorService.ACTION_STOP));
        Toast.makeText(this, "統計已存檔並結束", Toast.LENGTH_SHORT).show();
        handler.postDelayed(this::updateToggle, 500);
        handler.postDelayed(this::renderStats, 800);
    }

    private void pickDownTime() {
        int mod = Prefs.downMod(this);
        new TimePickerDialog(this, (view, h, m) -> {
            Prefs.putInt(this, Prefs.K_DOWN_MOD, h * 60 + m);
            Prefs.putBool(this, Prefs.K_BOARDED, false);
            updateToggle();
        }, mod / 60, mod % 60, true).show();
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
                        .setAction(MonitorService.ACTION_START).putExtra(MonitorService.EXTRA_TEST, true));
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
                int tests = Prefs.testCount(this);
                if (tests > 0) startForegroundService(new Intent(this, TestService.class));
                Toast.makeText(this, "已預約，" + Scheduler.describe(at) + " 開始通知"
                        + (tests > 0 ? "。先每分鐘送一則測試，共 " + tests + " 則" : ""),
                        Toast.LENGTH_LONG).show();
            } else {
                startForegroundService(new Intent(this, MonitorService.class)
                        .setAction(MonitorService.ACTION_START).putExtra(MonitorService.EXTRA_TEST, true));
                Toast.makeText(this, "已啟動，請查看通知列", Toast.LENGTH_SHORT).show();
            }
        }
        handler.postDelayed(this::updateToggle, 500);
    }

    private void updateToggle() {
        btnTime.setText("⏰ 預約開始 " + hhmm(scheduleMod) + "（點一下修改）");
        btnDownTime.setText("🚌 預計下山 " + hhmm(Prefs.downMod(this)) + "（點一下修改）");
        boolean stats = MonitorService.running && MonitorService.statsMode;
        btnBoarded.setEnabled(!stats);
        btnStats.setText(stats ? "統計中（" + MonitorService.statsCount + " 班）" : "📊 開始統計");
        btnStats.setEnabled(!stats);
        btnStatsStop.setEnabled(stats);
        btnToggle.setEnabled(!stats);
        btnTime.setEnabled(cbSchedule.isChecked());
        if (stats) {
            btnToggle.setText("統計中（通知暫停）");
        } else if (MonitorService.running) {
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

    /** 馬上送一則測試訊息；換手環之後用來確認訊息有切過去。 */
    private void sendTestNow() {
        if (!getSystemService(android.app.NotificationManager.class).areNotificationsEnabled()) {
            Toast.makeText(this, "通知被關閉了，請先到系統設定允許「行義路公車」通知", Toast.LENGTH_LONG).show();
            return;
        }
        btnTest.setEnabled(false);
        slow.execute(() -> {
            Board b = BusApi.load();
            MonitorService.sendTest(getApplicationContext(), "測試　" + MonitorService.nowHms(), b);
            handler.post(() -> {
                btnTest.setEnabled(true);
                Toast.makeText(this, "已送出測試訊息，請看手環", Toast.LENGTH_SHORT).show();
            });
        });
    }

    /** 檢查新版；manual 代表使用者自己按的，要把結果說出來。 */
    private void checkUpdate(boolean manual) {
        if (manual) btnCheck.setEnabled(false);
        slow.execute(() -> {
            String msg;
            try {
                int n = Updater.check(getApplicationContext());
                msg = n > 0 ? "有新版 v1.0." + n + "，按最上面的按鈕更新" : "已經是最新版";
            } catch (Exception e) {
                msg = "現在查不到，請稍後再試（" + e.getMessage() + "）";
            }
            String m = msg;
            handler.post(() -> {
                if (manual) {
                    btnCheck.setEnabled(true);
                    Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                }
                showUpdate();
            });
        });
    }

    private void showUpdate() {
        int n = Updater.available(this);
        btnUpdate.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        if (n > 0) btnUpdate.setText("⬆ 有新版 v1.0." + n + "，點一下更新");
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
        showUpdate();
        if (!Updater.checkedWithin(this, 30 * 60_000L)) checkUpdate(false);
        handler.removeCallbacks(autoRefresh);
        handler.post(autoRefresh);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scheduleMod", scheduleMod);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(autoRefresh);
    }

    @Override
    protected void onDestroy() {
        if (MonitorService.screen != null && MonitorService.screen.get() == this) MonitorService.screen = null;
        handler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        slow.shutdown();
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
