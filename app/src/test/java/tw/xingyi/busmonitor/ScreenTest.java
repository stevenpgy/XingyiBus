package tw.xingyi.busmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class ScreenTest {
    private Context app;

    @Before
    public void setUp() {
        app = RuntimeEnvironment.getApplication();
        // 不讓畫面在測試中自己去查新版
        Prefs.sp(app).edit().putLong("updateCheckedAt", System.currentTimeMillis()).commit();
        MonitorService.running = false;
        MonitorService.statsMode = false;
    }

    @After
    public void tearDown() {
        MonitorService.running = false;
        MonitorService.statsMode = false;
    }

    private static void collect(View v, List<String> out) {
        if (v.getVisibility() != View.VISIBLE) return;
        if (v instanceof TextView) out.add(((TextView) v).getText().toString());
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) collect(((ViewGroup) v).getChildAt(i), out);
        }
    }

    private static List<String> texts(Activity a) {
        List<String> out = new ArrayList<>();
        collect(a.findViewById(android.R.id.content), out);
        return out;
    }

    private static int find(List<String> t, String part) {
        for (int i = 0; i < t.size(); i++) if (t.get(i).contains(part)) return i;
        throw new AssertionError("畫面上找不到：" + part + "\n" + t);
    }

    private static View view(View v, String part) {
        if (v instanceof TextView && ((TextView) v).getText().toString().contains(part)) return v;
        if (v instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
                View r = view(((ViewGroup) v).getChildAt(i), part);
                if (r != null) return r;
            }
        }
        return null;
    }

    @Test
    public void buttonsFollowTheOrderOfUse() {
        List<String> t = texts(Robolectric.buildActivity(MainActivity.class).setup().get());
        String[] order = {"即時到站", "預約開始", "預計下山", "▶", "送測試訊息", "上車了", "📊 開始統計", "停止統計",
                "每分鐘送一則測試訊息", "優先路線排前面", "最晚班次統計", "重新整理", "5284 上山", "檢查新版"};
        for (int i = 1; i < order.length; i++) {
            assertTrue(order[i - 1] + " 應該在 " + order[i] + " 上面", find(t, order[i - 1]) < find(t, order[i]));
        }
    }

    @Test
    public void defaultsAreAsAgreed() {
        Activity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        assertEquals(5, Prefs.testCount(app));
        assertFalse(((CheckBox) view(a.findViewById(android.R.id.content), "優先路線排前面")).isChecked());
        assertTrue(texts(a).contains("508區, 536, 小36, 508"));
        assertEquals("", Prefs.activeRoutes(app));
        ((CheckBox) view(a.findViewById(android.R.id.content), "優先路線排前面")).setChecked(true);
        assertEquals("508區, 536, 小36, 508", Prefs.activeRoutes(app));
    }

    @Test
    public void downTimeIsKeptWhileReserved() {
        Prefs.putInt(app, Prefs.K_DOWN_MOD, 23 * 60);
        Prefs.setScheduledAt(app, System.currentTimeMillis() + 3_600_000L);
        Robolectric.buildActivity(MainActivity.class).setup();
        assertEquals(23 * 60, Prefs.downMod(app));
        Prefs.setScheduledAt(app, 0);
        Robolectric.buildActivity(MainActivity.class).setup();
        assertEquals(Prefs.DEFAULT_DOWN_MOD, Prefs.downMod(app));
    }

    private String title(int id) {
        Notification n = shadowOf(app.getSystemService(NotificationManager.class)).getNotification(id);
        return n == null ? null : n.extras.getString(Notification.EXTRA_TITLE);
    }

    /** 等背景讀取結束，直到標題符合或逾時。 */
    private boolean waitTitle(String prefix) throws Exception {
        for (int i = 0; i < 600; i++) {
            shadowOf(Looper.getMainLooper()).idle();
            String t = title(MonitorService.ID_ALERT);
            if (t != null && t.startsWith(prefix)) return true;
            Thread.sleep(100);
        }
        return false;
    }

    @Test
    public void reservationSendsTheTestsThenStops() throws Exception {
        Prefs.putInt(app, Prefs.K_TEST_COUNT, 3);
        Prefs.setScheduledAt(app, System.currentTimeMillis() + 3_600_000L);
        ServiceController<TestService> c = Robolectric.buildService(TestService.class).create().startCommand(0, 1);
        for (int k = 1; k <= 3; k++) {
            assertTrue("第 " + k + " 則", waitTitle("測試 " + k + "／3"));
            Notification n = shadowOf(app.getSystemService(NotificationManager.class))
                    .getNotification(MonitorService.ID_ALERT);
            assertEquals(MonitorService.CH_ALERT, n.getChannelId());
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60));
        }
        assertTrue(shadowOf(c.get()).isStoppedBySelf());
        c.destroy();
    }

    @Test
    public void cancelledReservationSendsNothing() {
        Prefs.setScheduledAt(app, 0);
        ServiceController<TestService> c = Robolectric.buildService(TestService.class).create().startCommand(0, 1);
        shadowOf(Looper.getMainLooper()).idle();
        assertNull(title(MonitorService.ID_ALERT));
        assertTrue(shadowOf(c.get()).isStoppedBySelf());
        c.destroy();
    }

    @Test
    public void startingNowMarksTheFirstRingsAsTests() throws Exception {
        Prefs.putInt(app, Prefs.K_TEST_COUNT, 2);
        Intent i = new Intent(app, MonitorService.class).setAction(MonitorService.ACTION_START)
                .putExtra(MonitorService.EXTRA_TEST, true);
        ServiceController<MonitorService> c = Robolectric.buildService(MonitorService.class, i)
                .create().startCommand(0, 1);
        assertTrue(waitTitle("測試 1／2"));
        c.destroy();
    }

    @Test
    public void updateScreenAsksForPermissionFirst() {
        shadowOf(app.getPackageManager()).setCanRequestPackageInstalls(false);
        Activity a = Robolectric.buildActivity(UpdateActivity.class).setup().get();
        assertNotNull(view(a.findViewById(android.R.id.content), "去允許"));
    }

    @Test
    public void newVersionIsAnnouncedOnce() {
        Prefs.sp(app).edit().putInt("updateLatest", 9999).commit();
        assertEquals(9999, Updater.available(app));
        Updater.notifyOnce(app, 9999);
        assertTrue(title(Updater.ID_UPDATE).contains("v1.0.9999"));
        app.getSystemService(NotificationManager.class).cancelAll();
        Updater.notifyOnce(app, 9999);
        assertNull(title(Updater.ID_UPDATE));
        assertTrue(texts(Robolectric.buildActivity(MainActivity.class).setup().get()).toString().contains("有新版 v1.0.9999"));
    }

    @Test
    public void updatingKeepsTheReservation() {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true);
        Prefs.setScheduledAt(app, System.currentTimeMillis() + 3_600_000L);
        new UpdateReceiver().onReceive(app, new Intent(Intent.ACTION_MY_PACKAGE_REPLACED));
        assertNotNull(shadowOf(app.getSystemService(android.app.AlarmManager.class)).getNextScheduledAlarm());
    }
}
