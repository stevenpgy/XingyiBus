package tw.xingyi.busmonitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 行義路溫泉區上山、下山兩個站牌合併後的即時看板。 */
public class Board {
    public static final int UP = 0;
    public static final int DOWN = 1;

    public String updateTime = "";
    /** 這筆資料取得的時間（毫秒），用來把剩餘秒數換算成到站時刻。 */
    public long fetchedAt = System.currentTimeMillis();
    public String error;
    /** 路線名稱 → [上山, 下山]。 */
    public final LinkedHashMap<String, Eta[]> rows = new LinkedHashMap<>();

    public static class Row {
        public final String route;
        public final Eta up;
        public final Eta down;
        public final boolean target;

        Row(String route, Eta up, Eta down, boolean target) {
            this.route = route;
            this.up = up;
            this.down = down;
            this.target = target;
        }

        /** 今天已經沒有後續班次：下山顯示末班車已過或今日未營運（下山沒資料時看上山）。 */
        public boolean noMoreBus() {
            Eta e = down != null ? down : up;
            return e != null && (e.sec == -3 || e.sec == -4);
        }

        /** 排序權重：下山越快到越前面，只有上山時間的其次，沒車的再其次，沒有後續班次的最後。 */
        long sortKey() {
            if (noMoreBus()) return 3_000_000L;
            if (down != null && down.active()) return down.sec;
            if (up != null && up.active()) return 1_000_000L + up.sec;
            return 2_000_000L;
        }
    }

    public static List<String> parseRoutes(String csv) {
        List<String> out = new ArrayList<>();
        if (csv == null) return out;
        for (String s : csv.split("[,，、\\s]+")) {
            String t = s.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /**
     * 站牌上所有路線都列入監控，排序規則：
     * 1. 優先路線（target）中還有班次的，依下山到站時間由快到慢；
     * 2. 其他路線中還有班次的，同樣依下山時間排序；
     * 3. 最後是所有沒有後續班次（X）的路線，優先路線在前。
     * 優先路線留空時，全部路線都視為優先路線。
     */
    public List<Row> orderedRows(String routesCsv) {
        List<String> targets = parseRoutes(routesCsv);
        List<Row> mine = new ArrayList<>();
        for (String r : targets) {
            Eta[] p = rows.get(r);
            if (p != null) mine.add(new Row(r, p[UP], p[DOWN], true));
        }
        List<Row> others = new ArrayList<>();
        for (Map.Entry<String, Eta[]> e : rows.entrySet()) {
            if (targets.contains(e.getKey())) continue;
            others.add(new Row(e.getKey(), e.getValue()[UP], e.getValue()[DOWN], targets.isEmpty()));
        }
        Collections.sort(mine, (a, b) -> Long.compare(a.sortKey(), b.sortKey()));
        Collections.sort(others, (a, b) -> Long.compare(a.sortKey(), b.sortKey()));
        List<Row> out = new ArrayList<>();
        List<Row> done = new ArrayList<>();
        for (Row r : mine) (r.noMoreBus() ? done : out).add(r);
        for (Row r : others) {
            if (!r.noMoreBus()) out.add(r);
        }
        for (Row r : others) {
            if (r.noMoreBus()) done.add(r);
        }
        out.addAll(done);
        return out;
    }

    /** 兩筆相鄰路線之間的分隔：優先路線與其他路線之間換行並標明「其他路線」，其餘用「; 」。 */
    private static String sep(Row prev, Row cur) {
        if (prev == null) return "";
        if (prev.target && !cur.target && !cur.noMoreBus()) return "\n其他路線：";
        return "; ";
    }

    /** 回傳下山預估時間在 leadMin 分鐘內、且最快到的監控路線，沒有則回傳 null。 */
    public Row leaveNow(String routesCsv, int leadMin) {
        Row best = null;
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target || r.down == null || !r.down.active()) continue;
            if (r.down.sec > leadMin * 60) continue;
            if (best == null || r.down.sec < best.down.sec) best = r;
        }
        return best;
    }

    /** 站牌上所有路線（至少一條有資料）的下山方向都已經沒有後續班次。 */
    public boolean allNoMoreBus(String routesCsv) {
        int n = 0;
        for (Row r : orderedRows(routesCsv)) {
            if (!r.noMoreBus()) return false;
            n++;
        }
        return n > 0;
    }

    /** 簡約內容，例如：508區(4:9); 536(12:16)，括號內是上山:下山的剩餘分鐘。 */
    public String compact(String routesCsv) {
        return compact(routesCsv, null);
    }

    public String compact(String routesCsv, Set<String> skip) {
        StringBuilder sb = new StringBuilder();
        Row prev = null;
        for (Row r : orderedRows(routesCsv)) {
            if (skip != null && skip.contains(r.route)) continue;
            sb.append(sep(prev, r));
            prev = r;
            if (r.noMoreBus()) {
                sb.append(r.route).append("(X)");
            } else {
                sb.append(r.route).append('(').append(Eta.compact(r.up)).append(':')
                        .append(Eta.compact(r.down)).append(')');
            }
        }
        return sb.length() == 0 ? (skip == null ? "目前查不到站牌資料。" : "") : sb.toString();
    }

    /** 超簡內容，只顯示下山剩餘分鐘，例如：508(9); 小36(16); 508區(X)。 */
    public String ultra(String routesCsv) {
        return ultra(routesCsv, null);
    }

    public String ultra(String routesCsv, Set<String> skip) {
        StringBuilder sb = new StringBuilder();
        Row prev = null;
        for (Row r : orderedRows(routesCsv)) {
            if (skip != null && skip.contains(r.route)) continue;
            sb.append(sep(prev, r));
            prev = r;
            sb.append(r.route).append('(')
                    .append(r.noMoreBus() ? "X" : Eta.compact(r.down)).append(')');
        }
        return sb.length() == 0 ? (skip == null ? "目前查不到站牌資料。" : "") : sb.toString();
    }

    public String summary(String routesCsv) {
        return summary(routesCsv, null);
    }

    public String summary(String routesCsv, Set<String> skip) {
        StringBuilder sb = new StringBuilder();
        Row prev = null;
        for (Row r : orderedRows(routesCsv)) {
            if (skip != null && skip.contains(r.route)) continue;
            if (prev != null) {
                sb.append('\n');
                if (prev.target && !r.target && !r.noMoreBus()) sb.append("── 其他路線 ──\n");
            }
            prev = r;
            if (r.noMoreBus()) {
                sb.append(r.route).append("　X 今天已無後續班次（").append(Eta.text(r.down)).append('）');
            } else {
                sb.append(r.route).append("　上山 ").append(Eta.text(r.up))
                        .append("｜下山 ").append(Eta.text(r.down));
            }
        }
        return sb.length() == 0 ? (skip == null ? "目前查不到站牌資料。" : "") : sb.toString();
    }

    /** 密集通知用：預計在 from～to 之間到達下山站牌的班次，依到站時刻排序。 */
    public static class Soon {
        public final String route;
        public final int sec;
        public final long at;

        Soon(String route, int sec, long at) {
            this.route = route;
            this.sec = sec;
            this.at = at;
        }

        /** 例如：508區 19分後 (22:19) 到 */
        public String line(long now) {
            long left = Math.max(0, at - now);
            int min = (int) (left / 60_000L);
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(at);
            String hm = String.format(Locale.TAIWAN, "%02d:%02d",
                    c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));
            return route + " " + (min <= 0 ? "1分內" : min + "分後") + " (" + hm + ") 到";
        }
    }

    public List<Soon> arrivalsBetween(long from, long to) {
        List<Soon> out = new ArrayList<>();
        for (Map.Entry<String, Eta[]> e : rows.entrySet()) {
            Eta d = e.getValue()[DOWN];
            if (d == null || !d.active()) continue;
            long at = fetchedAt + d.sec * 1000L;
            if (at >= from && at <= to) out.add(new Soon(e.getKey(), d.sec, at));
        }
        Collections.sort(out, (a, b) -> Long.compare(a.at, b.at));
        return out;
    }

    public static Set<String> routesOf(List<Soon> list) {
        Set<String> s = new HashSet<>();
        for (Soon x : list) s.add(x.route);
        return s;
    }
}
