package tw.xingyi.busmonitor;

import java.util.ArrayList;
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

    /** 先依使用者設定的順序排監控路線，其餘路線排在後面。路線留空時全部視為監控路線。 */
    public List<Row> orderedRows(String routesCsv) {
        List<String> targets = parseRoutes(routesCsv);
        List<Row> out = new ArrayList<>();
        for (String r : targets) {
            Eta[] p = rows.get(r);
            if (p != null) out.add(new Row(r, p[UP], p[DOWN], true));
        }
        for (Map.Entry<String, Eta[]> e : rows.entrySet()) {
            if (targets.contains(e.getKey())) continue;
            out.add(new Row(e.getKey(), e.getValue()[UP], e.getValue()[DOWN], targets.isEmpty()));
        }
        return out;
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

    /** 簡約內容，例如：508區(4:9); 536(12:16)，括號內是上山:下山的剩餘分鐘。 */
    public String compact(String routesCsv) {
        StringBuilder sb = new StringBuilder();
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(r.route).append('(').append(Eta.compact(r.up)).append(':')
                    .append(Eta.compact(r.down)).append(')');
        }
        return sb.length() == 0 ? "目前查不到監控路線的資料。" : sb.toString();
    }

    public String summary(String routesCsv) {
        StringBuilder sb = new StringBuilder();
        for (Row r : orderedRows(routesCsv)) {
            if (!r.target) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(r.route).append("　上山 ").append(Eta.text(r.up))
                    .append("｜下山 ").append(Eta.text(r.down));
        }
        return sb.length() == 0 ? "目前查不到監控路線的資料。" : sb.toString();
    }
}
