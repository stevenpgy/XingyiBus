package tw.xingyi.busmonitor;

import java.util.ArrayList;
import java.util.List;

/** 一次讀取站牌頁面的結果。 */
public class StopResult {
    public final String updateTime;
    public final List<BusInfo> buses;
    public final String error;
    public String warning;

    public StopResult(String updateTime, List<BusInfo> buses, String error) {
        this.updateTime = updateTime == null ? "" : updateTime;
        this.buses = buses == null ? new ArrayList<>() : buses;
        this.error = error;
    }

    public static StopResult failure(String message) {
        return new StopResult("", null, message);
    }

    public boolean hasAnyEta() {
        for (BusInfo b : buses) {
            if (!b.eta.isEmpty()) return true;
        }
        return false;
    }
}
