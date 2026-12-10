package tw.xingyi.busmonitor;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 讀取臺北市公車動態資訊系統（pda5284.gov.taipei）的即時資料。
 * 這是 5284 網頁本身用來顯示預估到站的 JSON 來源，不需要金鑰。
 * 會連網，必須在背景執行緒呼叫。
 */
public final class BusApi {
    public static final String BASE = "https://pda5284.gov.taipei/MQS/";
    /** 行義路溫泉區（往山上，去程）站位代號，對應 stop.jsp?sid=56720。 */
    public static final int UP_SLID = 182;
    /** 行義路溫泉區（往山下，返程）站位代號，對應 stop.jsp?sid=56752。 */
    public static final int DOWN_SLID = 7216;

    private static final Pattern ENTITY = Pattern.compile("&#x([0-9a-fA-F]+);");
    private static final Pattern ROUTE_LINK =
            Pattern.compile("route\\.jsp\\?rid=(\\d+)[^>]*>\\s*([^<]+?)\\s*<");

    /** 路線代號 → 路線名稱。先放 2026/12/06 實測到的對照，再以網頁內容更新。 */
    private static final Map<String, String> ROUTE_NAMES = new ConcurrentHashMap<>();
    private static volatile boolean namesLoaded = false;

    static {
        ROUTE_NAMES.put("15724", "128");
        ROUTE_NAMES.put("10441", "508");
        ROUTE_NAMES.put("10442", "508區");
        ROUTE_NAMES.put("10263", "536");
        ROUTE_NAMES.put("11093", "612");
        ROUTE_NAMES.put("11064", "小36");
        ROUTE_NAMES.put("11134", "小8");
        ROUTE_NAMES.put("19418", "小8區");
    }

    private BusApi() {
    }

    public static String pageUrl(boolean down) {
        return BASE + "stoplocation.jsp?slid=" + (down ? DOWN_SLID : UP_SLID);
    }

    public static Board load() {
        Board b = new Board();
        try {
            if (!namesLoaded) {
                try {
                    loadNames(UP_SLID);
                    loadNames(DOWN_SLID);
                    namesLoaded = true;
                } catch (Exception ignored) {
                    // 路線名稱讀取失敗時沿用內建對照，下次再試
                }
            }
            JSONObject up = new JSONObject(get(dynaUrl(UP_SLID)));
            JSONObject down = new JSONObject(get(dynaUrl(DOWN_SLID)));
            b.fetchedAt = System.currentTimeMillis();
            b.updateTime = timePart(decodeEntities(down.optString("UpdateTime", "")));
            add(b, up, Board.UP);
            add(b, down, Board.DOWN);
            if (b.rows.isEmpty()) b.error = "伺服器沒有回傳任何路線資料";
        } catch (Exception e) {
            b.error = "無法取得即時資料（" + e.getClass().getSimpleName() + "），請確認網路連線";
        }
        return b;
    }

    private static void add(Board b, JSONObject o, int idx) throws Exception {
        JSONArray arr = o.getJSONArray("Stop");
        for (int i = 0; i < arr.length(); i++) {
            String n1 = arr.getJSONObject(i).optString("n1", "");
            String[] f = n1.split(",", -1);
            if (f.length < 8) continue;
            String name = ROUTE_NAMES.get(f[2].trim());
            if (name == null) name = "路線" + f[2].trim();
            Eta[] pair = b.rows.get(name);
            if (pair == null) {
                pair = new Eta[2];
                b.rows.put(name, pair);
            }
            pair[idx] = Eta.fromFields(f);
        }
    }

    private static String dynaUrl(int slid) {
        return BASE + "StopLocationDyna?stoplocationid=" + slid + "&nocache=" + System.currentTimeMillis();
    }

    private static void loadNames(int slid) throws IOException {
        String html = get(BASE + "stoplocation.jsp?slid=" + slid);
        Matcher m = ROUTE_LINK.matcher(html);
        while (m.find()) {
            String name = decodeEntities(m.group(2)).trim();
            if (!name.isEmpty()) ROUTE_NAMES.put(m.group(1), name);
        }
    }

    private static String timePart(String s) {
        int i = s.lastIndexOf(' ');
        return i >= 0 ? s.substring(i + 1) : s;
    }

    static String decodeEntities(String s) {
        if (s == null || s.indexOf("&#x") < 0) return s == null ? "" : s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String rep;
            try {
                rep = new String(Character.toChars(Integer.parseInt(m.group(1), 16)));
            } catch (Exception e) {
                rep = m.group();
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) XingyiBus/1.0");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            Charset cs = StandardCharsets.UTF_8;
            String ct = c.getContentType();
            if (ct != null) {
                Matcher m = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE).matcher(ct);
                if (m.find()) {
                    try {
                        cs = Charset.forName(m.group(1));
                    } catch (Exception ignored) {
                        cs = StandardCharsets.UTF_8;
                    }
                }
            }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return new String(bo.toByteArray(), cs);
            }
        } finally {
            c.disconnect();
        }
    }
}
