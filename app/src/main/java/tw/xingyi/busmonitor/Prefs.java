package tw.xingyi.busmonitor;

import android.content.Context;
import android.content.SharedPreferences;

/** 使用者設定。 */
public final class Prefs {
    private static final String FILE = "settings2";
    public static final String DEFAULT_ROUTES = "508區, 536, 小36, 508";

    private Prefs() {
    }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 要監控的路線。 */
    public static String routes(Context c) {
        return sp(c).getString("routesV3", DEFAULT_ROUTES);
    }

    /** 是否把優先路線排在前面，預設不勾：所有路線一起依下山到站時間排序。 */
    public static boolean usePriority(Context c) {
        return sp(c).getBoolean(K_USE_PRIORITY, false);
    }

    /** 實際用來排序的優先路線；沒有勾選時回傳空字串，代表全部路線一視同仁。 */
    public static String activeRoutes(Context c) {
        return usePriority(c) ? routes(c) : "";
    }

    /** 按下「預約通知」後每分鐘送一則測試訊息，共幾則；預設 5，0 代表不送。 */
    public static int testCount(Context c) {
        return Math.max(0, Math.min(MAX_TEST_COUNT, sp(c).getInt(K_TEST_COUNT, 5)));
    }

    /** 出門走到站牌需要的分鐘數。 */
    public static int leadMin(Context c) {
        return sp(c).getInt("leadMin", 20);
    }

    /** 每隔幾分鐘響鈴提醒一次。 */
    public static int ringEveryMin(Context c) {
        return sp(c).getInt("ringEveryV2", 3);
    }

    /** true 時只在「下山預估時間 ≤ 出門所需時間」才響鈴。 */
    public static boolean onlyWhenLeave(Context c) {
        return sp(c).getBoolean("onlyLeave", false);
    }

    /** 啟動後幾分鐘自動停止，0 代表不自動停止。 */
    public static int maxRunMin(Context c) {
        return sp(c).getInt("maxMinV3", 0);
    }

    /** 是否使用預約開始時間。 */
    public static boolean useSchedule(Context c) {
        return sp(c).getBoolean("useSchedule", true);
    }

    /** 預約開始時間的預設值：每次打開 App 都從 21:00 開始，不沿用上次選的時間。 */
    public static final int DEFAULT_SCHEDULE_MOD = 21 * 60;

    public static void saveUseSchedule(Context c, boolean use) {
        sp(c).edit().putBoolean("useSchedule", use).apply();
    }

    /** 通知內容模式：一般、精簡、超簡（預設）。 */
    public static final int MODE_FULL = 0;
    public static final int MODE_COMPACT = 1;
    public static final int MODE_ULTRA = 2;

    public static int notifyMode(Context c) {
        int m = sp(c).getInt("notifyModeV2", MODE_ULTRA);
        return (m < MODE_FULL || m > MODE_ULTRA) ? MODE_ULTRA : m;
    }

    /** 尚未觸發的預約時間（毫秒），0 代表沒有預約。 */
    public static long scheduledAt(Context c) {
        return sp(c).getLong("scheduledAt", 0L);
    }

    public static void setScheduledAt(Context c, long at) {
        sp(c).edit().putLong("scheduledAt", at).apply();
    }

    /** 監控路線都沒有後續下山班次時自動停止，預設開啟。 */
    public static boolean stopWhenNoBus(Context c) {
        return sp(c).getBoolean("stopNoBus", true);
    }

    /** 每半小時把響鈴間隔減 1 分鐘（最低 1 分鐘），預設開啟。 */
    public static boolean ringDecrement(Context c) {
        return sp(c).getBoolean(K_DECREMENT, true);
    }

    /** 最晚班次統計的天數，預設 7 天。 */
    public static int statDays(Context c) {
        return Math.max(1, sp(c).getInt("statDays", 7));
    }

    // ===== 單項即時儲存：畫面上一修改就寫入，執行中的通知服務會立即套用 =====

    public static void putInt(Context c, String key, int v) {
        sp(c).edit().putInt(key, v).apply();
    }

    public static void putBool(Context c, String key, boolean v) {
        sp(c).edit().putBoolean(key, v).apply();
    }

    public static void putString(Context c, String key, String v) {
        sp(c).edit().putString(key, v == null ? "" : v.trim()).apply();
    }

    public static final String K_ROUTES = "routesV3";
    public static final String K_USE_PRIORITY = "usePriority";
    public static final String K_TEST_COUNT = "testCount";
    public static final int MAX_TEST_COUNT = 30;
    public static final String K_LEAD = "leadMin";
    public static final String K_RING = "ringEveryV2";
    public static final String K_ONLY_LEAVE = "onlyLeave";
    public static final String K_MAX = "maxMinV3";
    public static final String K_MODE = "notifyModeV2";
    public static final String K_STOP_NO_BUS = "stopNoBus";
    // 換新名稱，讓「每半小時減 1 分鐘」在更新後一律回到預設開啟
    public static final String K_DECREMENT = "ringDecrementV2";
    public static final String K_STAT_DAYS = "statDays";
    public static final String K_DOWN_MOD = "downMod";
    public static final String K_BUFFER = "bufferMin";
    public static final String K_DENSE = "dense";
    public static final String K_DENSE_SEC = "denseSec";
    public static final String K_BOARDED = "boarded";

    /** 預計下山時間的預設值 22:30；每次打開 App（通知未執行時）都回到這個時間。 */
    public static final int DEFAULT_DOWN_MOD = 22 * 60 + 30;

    public static int downMod(Context c) {
        return sp(c).getInt(K_DOWN_MOD, DEFAULT_DOWN_MOD);
    }

    /** 密集通知的緩衝時間（分鐘），預設 10。 */
    public static int bufferMin(Context c) {
        return Math.max(0, sp(c).getInt(K_BUFFER, 10));
    }

    /** 是否啟用密集通知，預設開啟。 */
    public static boolean dense(Context c) {
        return sp(c).getBoolean(K_DENSE, true);
    }

    /** 密集通知的即時通知間隔（秒），預設 30，最少 10 秒。 */
    public static int denseSec(Context c) {
        return Math.max(10, sp(c).getInt(K_DENSE_SEC, 30));
    }

    /** 是否已按下「上車了」；開始通知或修改預計下山時間時重設。 */
    public static boolean boarded(Context c) {
        return sp(c).getBoolean(K_BOARDED, false);
    }

    public static void save(Context c, String routes, int leadMin, int ringEvery,
                            boolean onlyLeave, int maxMin, int notifyMode, boolean stopNoBus) {
        sp(c).edit()
                .putString("routesV3", routes == null ? "" : routes.trim())
                .putInt("leadMin", Math.max(1, leadMin))
                .putInt("ringEveryV2", Math.max(1, ringEvery))
                .putBoolean("onlyLeave", onlyLeave)
                .putInt("maxMinV3", Math.max(0, maxMin))
                .putInt("notifyModeV2", notifyMode)
                .putBoolean("stopNoBus", stopNoBus)
                .apply();
    }
}
