package tw.xingyi.busmonitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 行義路溫泉區上山、下山兩個站牌合併後的即時看板。 */
public class Board {
    public static final int UP = 0;
    public static final int DOWN = 1;

    public String updateTime = "";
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
     * 監控路線依下山到站時間由快到慢排序，沒有後續班次的排最後，同分時維持使用者設定的順序。
     * 非監控路線用同樣規則排在監控路線之後。路線留空時全部視為監控路線。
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
        if (targets.isEmpty()) return others;
        mine.addAll(others);
        return mine;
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

    /** 所有監控路線（至少一條有資料）的下山方向都已經沒有後續班次。 */
    public boolean allNoMoreBus(String routesCsv) {
        int n = 0;
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target) continue;
            if (!r.noMoreBus()) return false;
            n++;
        }
        return n > 0;
    }

    /** 簡約內容，例如：508區(4:9); 536(12:16)，括號內是上山:下山的剩餘分鐘。 */
    public String compact(String routesCsv) {
        StringBuilder sb = new StringBuilder();
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target) continue;
            if (sb.length() > 0) sb.append("; ");
            if (r.noMoreBus()) {
                sb.append(r.route).append("(X)");
            } else {
                sb.append(r.route).append('(').append(Eta.compact(r.up)).append(':')
                        .append(Eta.compact(r.down)).append(')');
            }
        }
        return sb.length() == 0 ? "目前查不到監控路線的資料。" : sb.toString();
    }

    /** 超簡內容，只顯示下山剩餘分鐘，例如：508(9); 小36(16); 508區(X)。 */
    public String ultra(String routesCsv) {
        StringBuilder sb = new StringBuilder();
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(r.route).append('(')
                    .append(r.noMoreBus() ? "X" : Eta.compact(r.down)).append(')');
        }
        return sb.length() == 0 ? "目前查不到監控路線的資料。" : sb.toString();
    }

    public String summary(String routesCsv) {
        StringBuilder sb = new StringBuilder();
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target) continue;
            if (sb.length() > 0) sb.append('\n');
            if (r.noMoreBus()) {
                sb.append(r.route).append("　X 今天已無後續班次（").append(Eta.text(r.down)).append('）');
            } else {
                sb.append(r.route).append("　上山 ").append(Eta.text(r.up))
                        .append("｜下山 ").append(Eta.text(r.down));
            }
        }
        return sb.length() == 0 ? "目前查不到監控路線的資料。" : sb.toString();
    }
}
