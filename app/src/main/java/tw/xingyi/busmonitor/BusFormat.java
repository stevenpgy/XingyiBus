package tw.xingyi.busmonitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 路線篩選、排序與文字排版。 */
public final class BusFormat {
    private BusFormat() {
    }

    /** routesCsv 留空代表全部路線，可用逗號、頓號或空白分隔。 */
    public static List<BusInfo> filterAndSort(List<BusInfo> all, String routesCsv) {
        Set<String> wanted = new HashSet<>();
        if (routesCsv != null) {
            for (String s : routesCsv.split("[,，、\\s]+")) {
                if (!s.trim().isEmpty()) wanted.add(s.trim());
            }
        }
        List<BusInfo> out = new ArrayList<>();
        for (BusInfo b : all) {
            if (wanted.isEmpty() || wanted.contains(b.route)) out.add(b);
        }
        Collections.sort(out, (a, b) -> Integer.compare(a.sortKey, b.sortKey));
        return out;
    }

    public static String lines(List<BusInfo> list, boolean activeOnly) {
        StringBuilder sb = new StringBuilder();
        for (BusInfo b : list) {
            if (activeOnly && !b.isActive()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(b.route).append("：").append(b.eta.isEmpty() ? "—" : b.eta);
        }
        if (sb.length() == 0) {
            return activeOnly ? "目前沒有即將進站或營運中的公車。" : "沒有符合條件的路線。";
        }
        return sb.toString();
    }

    public static boolean anyWithin(List<BusInfo> list, int minutes) {
        for (BusInfo b : list) {
            if (b.isActive() && b.sortKey <= minutes) return true;
        }
        return false;
    }
}
