package tw.xingyi.busmonitor;

import android.content.Context;
import android.content.SharedPreferences;

/** 使用者設定。 */
public final class Prefs {
    private static final String FILE = "settings";

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean isDown(Context c) {
        return sp(c).getBoolean("down", true);
    }

    public static String routes(Context c) {
        return sp(c).getString("routes", "");
    }

    /** 0 代表每分鐘都響鈴提醒。 */
    public static int notifyUnderMin(Context c) {
        return sp(c).getInt("underMin", 0);
    }

    public static int maxRunMin(Context c) {
        return sp(c).getInt("maxMin", 60);
    }

    public static void save(Context c, boolean down, String routes, int underMin, int maxMin) {
        sp(c).edit()
                .putBoolean("down", down)
                .putString("routes", routes == null ? "" : routes.trim())
                .putInt("underMin", Math.max(0, underMin))
                .putInt("maxMin", Math.max(0, maxMin))
                .apply();
    }

    public static void saveDirection(Context c, boolean down) {
        sp(c).edit().putBoolean("down", down).apply();
    }
}
