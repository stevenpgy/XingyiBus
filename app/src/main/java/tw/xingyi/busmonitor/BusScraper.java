package tw.xingyi.busmonitor;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * 用隱藏的 WebView 開啟 5284 站牌頁，等網頁上的程式把到站時間填好後，再讀取表格內容。
 * 這樣不論到站時間是伺服器直接輸出或網頁載入後才補上，都讀得到。
 * 必須在主執行緒建立與呼叫。
 */
public class BusScraper {

    public interface Callback {
        void onResult(StopResult result);
    }

    private static final long POLL_MS = 700;
    private static final long TIMEOUT_MS = 15000;

    private static final String EXTRACT_JS =
            "(function(){"
                    + "var out={t:'',rows:[]};"
                    + "var body=document.body?document.body.innerText:'';"
                    + "var m=body.match(/更新時間[：:]\\s*([0-9]{1,2}:[0-9]{2}(:[0-9]{2})?)/);"
                    + "if(m)out.t=m[1];"
                    + "var trs=document.querySelectorAll('tr');"
                    + "for(var i=0;i<trs.length;i++){"
                    + "var tds=trs[i].querySelectorAll('td');"
                    + "if(tds.length<4)continue;"
                    + "var c=[];"
                    + "for(var j=0;j<4;j++){c.push((tds[j].innerText||'').replace(/\\s+/g,' ').trim());}"
                    + "if(c[2]==='去程'||c[2]==='返程')out.rows.push(c);"
                    + "}"
                    + "return JSON.stringify(out);"
                    + "})()";

    private final WebView web;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<Object[]> queue = new ArrayDeque<>();
    private Callback pending;
    private long startMs;
    private boolean destroyed;

    @SuppressLint("SetJavaScriptEnabled")
    public BusScraper(Context context) {
        web = new WebView(context);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setBlockNetworkImage(true);
        web.setWebViewClient(new WebViewClient());
    }

    public void fetch(String url, Callback cb) {
        if (destroyed) return;
        queue.add(new Object[]{url, cb});
        if (pending == null) next();
    }

    private void next() {
        Object[] item = queue.poll();
        if (item == null || destroyed) return;
        pending = (Callback) item[1];
        startMs = SystemClock.uptimeMillis();
        web.stopLoading();
        web.loadUrl((String) item[0]);
        handler.postDelayed(poll, 1200);
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (pending == null || destroyed) return;
            web.evaluateJavascript(EXTRACT_JS, BusScraper.this::handle);
        }
    };

    private void handle(String value) {
        if (pending == null || destroyed) return;
        StopResult r = parse(value);
        long elapsed = SystemClock.uptimeMillis() - startMs;
        if (r != null && r.hasAnyEta()) {
            finish(r);
        } else if (elapsed >= TIMEOUT_MS) {
            if (r == null || r.buses.isEmpty()) {
                finish(StopResult.failure("無法讀取站牌資料，請確認網路連線"));
            } else {
                r.warning = "⚠️ 網頁沒有提供到站時間";
                finish(r);
            }
        } else {
            handler.postDelayed(poll, POLL_MS);
        }
    }

    private void finish(StopResult r) {
        Callback cb = pending;
        pending = null;
        handler.removeCallbacks(poll);
        web.stopLoading();
        if (cb != null) cb.onResult(r);
        next();
    }

    static StopResult parse(String value) {
        if (value == null) return null;
        try {
            Object o = new JSONTokener(value).nextValue();
            if (!(o instanceof String)) return null;
            JSONObject j = new JSONObject((String) o);
            JSONArray rows = j.getJSONArray("rows");
            List<BusInfo> list = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONArray c = rows.getJSONArray(i);
                list.add(new BusInfo(c.optString(0), c.optString(1), c.optString(2), c.optString(3)));
            }
            return new StopResult(j.optString("t", ""), list, null);
        } catch (Exception e) {
            return null;
        }
    }

    public void destroy() {
        destroyed = true;
        pending = null;
        queue.clear();
        handler.removeCallbacksAndMessages(null);
        web.stopLoading();
        web.destroy();
    }
}
