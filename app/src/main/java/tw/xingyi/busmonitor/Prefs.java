package tw.xingyi.busmonitor;

import android.content.Context;
import android.content.SharedPreferences;

/** 使用者設定。 */
public final class Prefs {
    private static final String FILE = "settings2";
    public static final String DEFAULT_ROUTES = "508, 508區, 612, 小8";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** 要監控的路線，預設是上山到惇敘工商再折返的四條路線。 */
    public static String routes(Context c) {
        return sp(c).getString("routes", DEFAULT_ROUTES);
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
        return sp(c).getInt("maxMin", 60);
    }

    /** 是否使用預約開始時間。 */
    public static boolean useSchedule(Context c) {
        return sp(c).getBoolean("useSchedule", true);
    }

    /** 預約開始時間（一天中的第幾分鐘），預設 21:30。 */
    public static int scheduleMinuteOfDay(Context c) {
        return sp(c).getInt("scheduleMod", 21 * 60 + 30);
    }

    public static void saveSchedule(Context c, boolean use, int minuteOfDay) {
        sp(c).edit().putBoolean("useSchedule", use).putInt("scheduleMod", minuteOfDay).apply();
    }

    /** 尚未觸發的預約時間（毫秒），0 代表沒有預約。 */
    public static long scheduledAt(Context c) {
        return sp(c).getLong("scheduledAt", 0L);
    }

    public static void setScheduledAt(Context c, long at) {
        sp(c).edit().putLong("scheduledAt", at).apply();
    }

    public static void save(Context c, String routes, int leadMin, int ringEvery,
                            boolean onlyLeave, int maxMin) {
        sp(c).edit()
                .putString("routes", routes == null ? "" : routes.trim())
                .putInt("leadMin", Math.max(1, leadMin))
                .putInt("ringEveryV2", Math.max(1, ringEvery))
                .putBoolean("onlyLeave", onlyLeave)
                .putInt("maxMin", Math.max(0, maxMin))
                .apply();
    }
}
