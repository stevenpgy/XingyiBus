package tw.xingyi.busmonitor;

import android.content.Context;
import android.content.SharedPreferences;

/** 使用者設定。 */
public final class Prefs {
    private static final String FILE = "settings2";
    public static final String DEFAULT_ROUTES = "508區, 536, 小36, 508";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 要監控的路線。 */
    public static String routes(Context c) {
        return sp(c).getString("routesV3", DEFAULT_ROUTES);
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

    /** 通知是否使用簡約內容，預設是。 */
    public static boolean compact(Context c) {
        return sp(c).getBoolean("compact", true);
    }

    /** 尚未觸發的預約時間（毫秒），0 代表沒有預約。 */
    public static long scheduledAt(Context c) {
        return sp(c).getLong("scheduledAt", 0L);
    }

    public static void setScheduledAt(Context c, long at) {
        sp(c).edit().putLong("scheduledAt", at).apply();
    }

    public static void save(Context c, String routes, int leadMin, int ringEvery,
                            boolean onlyLeave, int maxMin, boolean compact) {
        sp(c).edit()
                .putString("routesV3", routes == null ? "" : routes.trim())
                .putInt("leadMin", Math.max(1, leadMin))
                .putInt("ringEveryV2", Math.max(1, ringEvery))
                .putBoolean("onlyLeave", onlyLeave)
                .putInt("maxMinV3", Math.max(0, maxMin))
                .putBoolean("compact", compact)
                .apply();
    }
}
