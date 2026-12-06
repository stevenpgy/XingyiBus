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
        return sp(c).getInt("ringEvery", 1);
    }

    /** true 時只在「下山預估時間 ≤ 出門所需時間」才響鈴。 */
    public static boolean onlyWhenLeave(Context c) {
        return sp(c).getBoolean("onlyLeave", false);
    }

    /** 啟動後幾分鐘自動停止，0 代表不自動停止。 */
    public static int maxRunMin(Context c) {
        return sp(c).getInt("maxMin", 60);
    }

    public static void save(Context c, String routes, int leadMin, int ringEvery,
                            boolean onlyLeave, int maxMin) {
        sp(c).edit()
                .putString("routes", routes == null ? "" : routes.trim())
                .putInt("leadMin", Math.max(1, leadMin))
                .putInt("ringEvery", Math.max(1, ringEvery))
                .putBoolean("onlyLeave", onlyLeave)
                .putInt("maxMin", Math.max(0, maxMin))
                .apply();
    }
}
