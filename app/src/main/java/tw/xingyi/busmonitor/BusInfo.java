package tw.xingyi.busmonitor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 一筆路線的即時到站資訊。 */
public class BusInfo {
    private static final Pattern MIN = Pattern.compile("(\\d+)\\s*分");

    public final String route;
    public final String stop;
    public final String direction;
    public final String eta;
    public final int sortKey;

    public BusInfo(String route, String stop, String direction, String eta) {
        this.route = route == null ? "" : route.trim();
        this.stop = stop == null ? "" : stop.trim();
        this.direction = direction == null ? "" : direction.trim();
        this.eta = eta == null ? "" : eta.trim();
        this.sortKey = parseSortKey(this.eta);
    }

    /** 把預估到站文字轉成排序權重，數字越小越快到。 */
    static int parseSortKey(String eta) {
        if (eta.isEmpty()) return 9999;
        if (eta.contains("進站中")) return 0;
        if (eta.contains("將到站")) return 1;
        Matcher m = MIN.matcher(eta);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                return 9999;
            }
        }
        if (eta.contains("未發車")) return 8000;
        if (eta.contains("發車")) return 5000;
        return 9999;
    }

    /** 營運中或有發車時間的車次。 */
    public boolean isActive() {
        return sortKey < 9000;
    }
}
