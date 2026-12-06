package tw.xingyi.busmonitor;

/**
 * 一筆預估到站資料。秒數取自 5284 StopLocationDyna 的 n1 欄位第 8 欄：
 * 大於等於 0 為剩餘秒數，-1 尚未發車，-2 交管不停靠，-3 末班車已過，-4 今日未營運。
 */
public class Eta {
    public final int sec;
    public final String text;

    public Eta(int sec, String text) {
        this.sec = sec;
        this.text = text;
    }

    static Eta fromFields(String[] f) {
        int sec;
        try {
            sec = Integer.parseInt(f[7].trim());
        } catch (Exception e) {
            sec = Integer.MIN_VALUE;
        }
        String dep = f.length > 3 ? BusApi.decodeEntities(f[3]).trim() : "";
        return new Eta(sec, describe(sec, dep));
    }

    static String describe(int sec, String dep) {
        if (sec >= 0) {
            if (sec < 180) return "將到站";
            return (sec / 60) + "分";
        }
        switch (sec) {
            case -1:
                return dep.contains(":") ? dep + " 發車" : "尚未發車";
            case -2:
                return "交管不停靠";
            case -3:
                return "末班車已過";
            case -4:
                return "今日未營運";
            default:
                return "—";
        }
    }

    public boolean active() {
        return sec >= 0;
    }

    /** 簡約格式：營運中顯示剩餘分鐘數，其他狀態顯示 -。 */
    public static String compact(Eta e) {
        if (e == null || !e.active()) return "-";
        return String.valueOf(e.sec / 60);
    }

    public static String text(Eta e) {
        return e == null ? "—" : e.text;
    }
}
