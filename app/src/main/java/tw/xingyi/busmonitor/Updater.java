package tw.xingyi.busmonitor;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 檢查 GitHub Releases 有沒有新版。有新版時先下載並核對，再發通知；點通知就進入安裝。
 * 只連本 App 自己的 repo，安裝時仍由 Android 核對簽章並請使用者按一次「安裝」。
 */
public final class Updater {
    static final String CH_UPDATE = "update";
    static final int ID_UPDATE = 6;
    private static final int JOB_ID = 100;
    private static final long JOB_PERIOD_MS = 6 * 3_600_000L;
    private static final String API =
            "https://api.github.com/repos/stevenpgy/XingyiBus/releases/latest";
    private static final Pattern TAG = Pattern.compile("v1\\.0\\.(\\d+)");
    private static final long MAX_APK_BYTES = 20_000_000L;

    private static final String K_LATEST = "updateLatest";
    private static final String K_URL = "updateUrl";
    private static final String K_SHA = "updateSha";
    private static final String K_CHECKED = "updateCheckedAt";
    private static final String K_NOTIFIED = "updateNotified";

    private Updater() {
    }

    /** 版本標籤 v1.0.N 的 N；格式不對回傳 0。N 與 versionCode 相同。 */
    static int parseTag(String tag) {
        Matcher m = TAG.matcher(tag == null ? "" : tag.trim());
        if (!m.matches()) return 0;
        try {
            return Integer.parseInt(m.group(1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static int installedCode(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return Integer.MAX_VALUE;
        }
    }

    /** 已知的新版號碼；沒有新版回傳 0。 */
    static int available(Context c) {
        int n = Prefs.sp(c).getInt(K_LATEST, 0);
        return n > installedCode(c) ? n : 0;
    }

    static boolean checkedWithin(Context c, long ms) {
        long d = System.currentTimeMillis() - Prefs.sp(c).getLong(K_CHECKED, 0L);
        return d >= 0 && d < ms;
    }

    static File apkFile(Context c) {
        return new File(c.getCacheDir(), "update.apk");
    }

    /** 每 6 小時在背景檢查一次；已經排好就不重排。排不成只是少了背景檢查，不可以讓 App 打不開。 */
    static void scheduleJob(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js.getPendingJob(JOB_ID) != null) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, UpdateJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPeriodic(JOB_PERIOD_MS)
                    .build());
        } catch (RuntimeException e) {
            Log.w("XingyiBus", "無法排定新版檢查", e);
        }
    }

    /** 查詢最新版，回傳新版號碼；已是最新回傳 0。不可在主執行緒呼叫。 */
    static synchronized int check(Context c) throws Exception {
        JSONObject r = new JSONObject(new String(
                fetch(API, 2_000_000L), StandardCharsets.UTF_8));
        int n = parseTag(r.optString("tag_name"));
        String url = "";
        String sha = "";
        JSONArray assets = r.optJSONArray("assets");
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            if (!a.optString("name").endsWith(".apk")) continue;
            url = a.optString("browser_download_url");
            String d = a.optString("digest");
            sha = d.startsWith("sha256:") ? d.substring(7) : "";
            break;
        }
        if (n == 0 || !url.startsWith("https://github.com/stevenpgy/XingyiBus/")) {
            throw new IOException("找不到安裝檔");
        }
        Prefs.sp(c).edit().putInt(K_LATEST, n).putString(K_URL, url).putString(K_SHA, sha)
                .putLong(K_CHECKED, System.currentTimeMillis()).apply();
        return available(c);
    }

    /** 確認新版安裝檔已下載而且正確；還沒有就下載。不可在主執行緒呼叫。 */
    static synchronized File ensureDownloaded(Context c) throws Exception {
        File f = apkFile(c);
        if (valid(c, f)) return f;
        byte[] data = fetch(Prefs.sp(c).getString(K_URL, ""), MAX_APK_BYTES);
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
        if (!valid(c, f)) {
            f.delete();
            throw new IOException("下載的檔案不正確，請再試一次");
        }
        return f;
    }

    /** 內容指紋要和 GitHub 公布的一致，而且是同一個 App 的新版。 */
    private static boolean valid(Context c, File f) throws Exception {
        if (!f.exists()) return false;
        String sha = Prefs.sp(c).getString(K_SHA, "");
        if (!sha.isEmpty() && !sha.equalsIgnoreCase(sha256(f))) return false;
        PackageInfo p = c.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        return p != null && c.getPackageName().equals(p.packageName)
                && p.versionCode == Prefs.sp(c).getInt(K_LATEST, 0)
                && p.versionCode > installedCode(c);
    }

    /** 同一個新版只通知一次。 */
    static void notifyOnce(Context c, int n) {
        if (Prefs.sp(c).getInt(K_NOTIFIED, 0) == n) return;
        MonitorService.createChannels(c);
        PendingIntent pi = PendingIntent.getActivity(c, 20,
                new Intent(c, UpdateActivity.class).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(NotificationManager.class).notify(ID_UPDATE,
                new Notification.Builder(c, CH_UPDATE)
                        .setSmallIcon(R.drawable.ic_bus)
                        .setContentTitle("行義路公車有新版 v1.0." + n)
                        .setContentText("點一下就能安裝，統計資料會保留")
                        .setContentIntent(pi)
                        .setAutoCancel(true)
                        .build());
        Prefs.putInt(c, K_NOTIFIED, n);
    }

    static void clearAfterUpdate(Context c) {
        apkFile(c).delete();
        c.getSystemService(NotificationManager.class).cancel(ID_UPDATE);
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    private static byte[] fetch(String url, long max) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "XingyiBus");
        try {
            int code = h.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > max) throw new IOException("檔案太大");
                }
                return bo.toByteArray();
            }
        } finally {
            h.disconnect();
        }
    }
}
