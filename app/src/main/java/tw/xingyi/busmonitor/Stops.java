package tw.xingyi.busmonitor;

/** 行義路溫泉區（舊站名「行義路三」）兩個方向的站牌。 */
public final class Stops {
    public static final String DOWN_URL = "https://pda5284.gov.taipei/MQS/stop.jsp?sid=56752";
    public static final String UP_URL = "https://pda5284.gov.taipei/MQS/stop.jsp?sid=56720";

    private Stops() {
    }

    public static String url(boolean down) {
        return down ? DOWN_URL : UP_URL;
    }

    public static String name(boolean down) {
        return down ? "行義路溫泉區（往山下）" : "行義路溫泉區（往山上）";
    }
}
