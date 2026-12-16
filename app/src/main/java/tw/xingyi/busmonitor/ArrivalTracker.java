package tw.xingyi.busmonitor;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 記錄下山站牌各路線的實際到站時間，並統計最晚班次。
 * <p>
 * 到站判斷：某路線下山顯示「將到站」（3 分鐘內），下一次查詢時變成下一班（時間明顯變長）、
 * 尚未發車、末班車已過或今日未營運，就把上一筆的預估到站時刻記為這班車的到站時間。
 * <p>
 * 統計 A（每日最晚）：每天每條路線看到的最後一次到站時間；只採計之後有看到「末班車已過」的日子，
 * 確保那天的最後一班確實被記錄到。
 * 統計 B（開啟期間最晚）：每次通知從開始到停止，各路線最後一次到站時間，在停止時存檔。
 * <p>
 * 一天以凌晨 4 點為分界，凌晨 0～4 點的班次算前一天，時間以「24:10」這類分鐘數保存，平均才不會出錯。
 * 資料存在 App 內部的 arrivals.json，保留 60 天。只能在主執行緒呼叫。
 */
public final class ArrivalTracker {

    private static final String FILE = "arrivals.json";
    private static final int DAY_SPLIT_HOUR = 4;
    private static final int KEEP_DAYS = 60;
    private static final int SOON_SEC = 180;
    private static final long MAX_GAP_MS = 5 * 60_000L;
    private static final long DEDUPE_MS = 3 * 60_000L;

    private static ArrivalTracker instance;

    public static synchronized ArrivalTracker get(Context c) {
        if (instance == null) instance = new ArrivalTracker(c.getApplicationContext());
        return instance;
    }

    private final File file;
    private JSONObject data;
    private final Map<String, Eta> prevDown = new HashMap<>();
    private final Map<String, Long> prevTime = new HashMap<>();
    private final Map<String, Long> lastArrival = new HashMap<>();
    /** 班距用：上一班的到站時刻；中間若有超過 5 分鐘沒查詢（可能漏看班次）就清除。 */
    private final Map<String, Long> hwLast = new HashMap<>();
    private static final long HW_MIN_MS = 60_000L;
    private static final long HW_MAX_MS = 180 * 60_000L;
    private Map<String, Integer> session;
    private String sessionDay;
    private int sessionCount;

    private ArrivalTracker(Context c) {
        file = new File(c.getFilesDir(), FILE);
        load();
    }

    // ===== 時間換算 =====

    static String serviceDay(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms - DAY_SPLIT_HOUR * 3_600_000L);
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.getTime());
    }

    /** 從營運日的 0 點算起的分鐘數；凌晨 0～4 點會大於 1440。 */
    static int serviceMinutes(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        if (c.get(Calendar.HOUR_OF_DAY) < DAY_SPLIT_HOUR) m += 1440;
        return m;
    }

    public static String fmt(int minutes) {
        int m = ((minutes % 1440) + 1440) % 1440;
        return String.format(Locale.TAIWAN, "%02d:%02d", m / 60, m % 60);
    }

    // ===== 記錄 =====

    /** 每次查詢後呼叫，依前後兩筆資料判斷是否有車到站。 */
    public void observe(Board b, long now) {
        if (b == null || b.error != null) return;
        boolean changed = false;
        for (Map.Entry<String, Eta[]> e : b.rows.entrySet()) {
            String route = e.getKey();
            Eta cur = e.getValue()[Board.DOWN];
            Eta prev = prevDown.get(route);
            Long pt = prevTime.get(route);
            if (pt == null || now - pt > MAX_GAP_MS) hwLast.remove(route);
            if (prev != null && pt != null && now - pt <= MAX_GAP_MS && now > pt
                    && prev.active() && prev.sec <= SOON_SEC) {
                boolean gone = cur == null || !cur.active() || cur.sec > prev.sec + 120;
                if (gone) {
                    long at = Math.min(now, pt + prev.sec * 1000L);
                    Long last = lastArrival.get(route);
                    if (last == null || at - last > DEDUPE_MS) {
                        recordArrival(route, at);
                        Long hl = hwLast.get(route);
                        if (hl != null && at - hl >= HW_MIN_MS && at - hl <= HW_MAX_MS) {
                            recordHeadway(route, at, (int) ((at - hl) / 1000L));
                        }
                        hwLast.put(route, at);
                        lastArrival.put(route, at);
                        changed = true;
                    }
                }
            }
            if (cur != null && cur.sec == -3) changed |= confirmLast(route, now);
            if (cur != null) {
                prevDown.put(route, cur);
                prevTime.put(route, now);
            }
        }
        if (changed) save();
    }

    private void recordArrival(String route, long at) {
        try {
            String day = serviceDay(at);
            int m = serviceMinutes(at);
            JSONObject daily = data.getJSONObject("daily");
            JSONObject d = daily.optJSONObject(day);
            if (d == null) {
                d = new JSONObject();
                daily.put(day, d);
            }
            JSONObject r = d.optJSONObject(route);
            if (r == null || m >= r.optInt("t", -1)) {
                r = new JSONObject();
                r.put("t", m);
                r.put("c", false);
                d.put(route, r);
            }
            if (session != null) {
                sessionCount++;
                Integer old = session.get(route);
                if (old == null || m > old) session.put(route, m);
                // 暫存進行中的紀錄，即使 App 被系統強制結束也不會遺失
                data.put("cur", sessionJson());
            }
        } catch (Exception ignored) {
            // 記錄失敗不影響查詢與通知
        }
    }

    /** 記錄同一路線前後兩班車的間隔（秒）。 */
    private void recordHeadway(String route, long at, int sec) {
        try {
            JSONObject hw = data.getJSONObject("hw");
            String day = serviceDay(at);
            JSONObject d = hw.optJSONObject(day);
            if (d == null) {
                d = new JSONObject();
                hw.put(day, d);
            }
            JSONArray arr = d.optJSONArray(route);
            if (arr == null) {
                arr = new JSONArray();
                d.put(route, arr);
            }
            arr.put(sec);
        } catch (Exception ignored) {
            // 略過
        }
    }

    /** 看到「末班車已過」時，確認今天這條路線的最後一班已經記錄到。 */
    private boolean confirmLast(String route, long now) {
        try {
            JSONObject d = data.getJSONObject("daily").optJSONObject(serviceDay(now));
            if (d == null) return false;
            JSONObject r = d.optJSONObject(route);
            if (r == null || r.optBoolean("c", false)) return false;
            r.put("c", true);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ===== 開啟期間（通知開始到停止） =====

    public void startSession(long now) {
        finalizeOrphan();
        session = new HashMap<>();
        sessionDay = serviceDay(now);
        sessionCount = 0;
    }

    /** 這次開啟期間記錄到的到站班次數。 */
    public int sessionCount() {
        return sessionCount;
    }

    public void endSession() {
        if (session == null) return;
        try {
            if (!session.isEmpty()) data.getJSONArray("sessions").put(sessionJson());
            data.remove("cur");
        } catch (Exception ignored) {
            // 略過
        }
        session = null;
        save();
    }

    private JSONObject sessionJson() throws Exception {
        JSONObject s = new JSONObject();
        s.put("d", sessionDay);
        JSONObject r = new JSONObject();
        for (Map.Entry<String, Integer> e : session.entrySet()) r.put(e.getKey(), e.getValue());
        s.put("r", r);
        return s;
    }

    /** 上一次通知被系統強制結束、沒有正常存檔時，把暫存的紀錄補存進去。 */
    private void finalizeOrphan() {
        try {
            JSONObject cur = data.optJSONObject("cur");
            if (cur != null && session == null) {
                JSONObject r = cur.optJSONObject("r");
                if (r != null && r.length() > 0) data.getJSONArray("sessions").put(cur);
                data.remove("cur");
                save();
            }
        } catch (Exception ignored) {
            // 略過
        }
    }

    // ===== 統計 =====

    public static class Stat {
        public final String route;
        public int dailySum;
        public int dailyN;
        public int sessSum;
        public int sessN;
        public long hwSumSec;
        public int hwN;

        Stat(String route) {
            this.route = route;
        }

        public Integer dailyAvg() {
            return dailyN == 0 ? null : Math.round((float) dailySum / dailyN);
        }

        public Integer sessAvg() {
            return sessN == 0 ? null : Math.round((float) sessSum / sessN);
        }

        /** 平均班距（分鐘），沒有資料時為 null。 */
        public Integer headwayMin() {
            return hwN == 0 ? null : Math.round(hwSumSec / 60f / hwN);
        }
    }

    /** 營運日是否為假日（週六、週日）。 */
    static boolean isWeekend(String day) {
        try {
            Calendar c = Calendar.getInstance();
            c.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(day));
            int w = c.get(Calendar.DAY_OF_WEEK);
            return w == Calendar.SATURDAY || w == Calendar.SUNDAY;
        } catch (Exception e) {
            return false;
        }
    }

    /** 今天（營運日）是否為假日。 */
    public static boolean todayIsWeekend(long now) {
        return isWeekend(serviceDay(now));
    }

    /** 從今天往回找，最近 days 個同類型（平常日或假日）的營運日。 */
    static Set<String> recentDays(int days, long now, boolean weekend) {
        Set<String> out = new HashSet<>();
        for (int i = 0; i <= KEEP_DAYS && out.size() < Math.max(1, days); i++) {
            String d = serviceDay(now - i * 86_400_000L);
            if (isWeekend(d) == weekend) out.add(d);
        }
        return out;
    }

    /**
     * 最近 days 個平常日（weekend=false）或假日（weekend=true）的統計，
     * 依「每日最晚」由晚到早排序。
     */
    public List<Stat> stats(int days, long now, boolean weekend) {
        Set<String> allowed = recentDays(days, now, weekend);
        Map<String, Stat> map = new LinkedHashMap<>();
        try {
            JSONObject daily = data.getJSONObject("daily");
            Iterator<String> it = daily.keys();
            while (it.hasNext()) {
                String day = it.next();
                if (!allowed.contains(day)) continue;
                JSONObject d = daily.getJSONObject(day);
                Iterator<String> rit = d.keys();
                while (rit.hasNext()) {
                    String route = rit.next();
                    JSONObject r = d.getJSONObject(route);
                    if (!r.optBoolean("c", false)) continue;
                    Stat st = map.get(route);
                    if (st == null) map.put(route, st = new Stat(route));
                    st.dailySum += r.getInt("t");
                    st.dailyN++;
                }
            }
            JSONObject hw = data.getJSONObject("hw");
            Iterator<String> hit = hw.keys();
            while (hit.hasNext()) {
                String day = hit.next();
                if (!allowed.contains(day)) continue;
                JSONObject d = hw.getJSONObject(day);
                Iterator<String> rit = d.keys();
                while (rit.hasNext()) {
                    String route = rit.next();
                    JSONArray arr = d.getJSONArray(route);
                    Stat st = map.get(route);
                    if (st == null) map.put(route, st = new Stat(route));
                    for (int i = 0; i < arr.length(); i++) {
                        st.hwSumSec += arr.getInt(i);
                        st.hwN++;
                    }
                }
            }
            JSONArray sessions = data.getJSONArray("sessions");
            for (int i = 0; i < sessions.length(); i++) {
                JSONObject s = sessions.getJSONObject(i);
                if (!allowed.contains(s.optString("d", ""))) continue;
                JSONObject r = s.getJSONObject("r");
                Iterator<String> rit = r.keys();
                while (rit.hasNext()) {
                    String route = rit.next();
                    Stat st = map.get(route);
                    if (st == null) map.put(route, st = new Stat(route));
                    st.sessSum += r.getInt(route);
                    st.sessN++;
                }
            }
        } catch (Exception ignored) {
            // 資料有問題時回傳目前算得出的部分
        }
        List<Stat> out = new ArrayList<>(map.values());
        Collections.sort(out, (a, b) -> {
            int ka = a.dailyAvg() != null ? a.dailyAvg() : (a.sessAvg() != null ? a.sessAvg() - 100000 : -200000);
            int kb = b.dailyAvg() != null ? b.dailyAvg() : (b.sessAvg() != null ? b.sessAvg() - 100000 : -200000);
            return Integer.compare(kb, ka);
        });
        return out;
    }

    // ===== 存檔 =====

    private void load() {
        try {
            if (file.exists()) {
                byte[] buf = new byte[(int) file.length()];
                try (FileInputStream in = new FileInputStream(file)) {
                    int off = 0;
                    while (off < buf.length) {
                        int n = in.read(buf, off, buf.length - off);
                        if (n < 0) break;
                        off += n;
                    }
                }
                data = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            data = null;
        }
        try {
            if (data == null) data = new JSONObject();
            if (data.optJSONObject("daily") == null) data.put("daily", new JSONObject());
            if (data.optJSONArray("sessions") == null) data.put("sessions", new JSONArray());
            if (data.optJSONObject("hw") == null) data.put("hw", new JSONObject());
        } catch (Exception ignored) {
            // 不會發生
        }
    }

    private void save() {
        try {
            prune();
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(file)) {
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(data.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {
            // 存檔失敗下次再試
        }
    }

    private void prune() throws Exception {
        String cutoff = serviceDay(System.currentTimeMillis() - KEEP_DAYS * 86_400_000L);
        JSONObject daily = data.getJSONObject("daily");
        List<String> old = new ArrayList<>();
        Iterator<String> it = daily.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (k.compareTo(cutoff) < 0) old.add(k);
        }
        for (String k : old) daily.remove(k);
        JSONObject hw = data.getJSONObject("hw");
        List<String> oldHw = new ArrayList<>();
        Iterator<String> hit = hw.keys();
        while (hit.hasNext()) {
            String k = hit.next();
            if (k.compareTo(cutoff) < 0) oldHw.add(k);
        }
        for (String k : oldHw) hw.remove(k);
        JSONArray sessions = data.getJSONArray("sessions");
        JSONArray keep = new JSONArray();
        for (int i = 0; i < sessions.length(); i++) {
            JSONObject s = sessions.getJSONObject(i);
            if (s.optString("d", "").compareTo(cutoff) >= 0) keep.put(s);
        }
        data.put("sessions", keep);
    }
}
