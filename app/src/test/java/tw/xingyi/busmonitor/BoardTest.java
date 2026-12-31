package tw.xingyi.busmonitor;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BoardTest {
    static final String MINE = "508區, 536, 小36, 508";

    static Board board() {
        Board b = new Board();
        put(b, "508", 9 * 60);
        put(b, "612", 45 * 60);
        put(b, "128", 3 * 60);
        put(b, "小36", 16 * 60);
        put(b, "508區", -3);
        return b;
    }

    static void put(Board b, String route, int downSec) {
        b.rows.put(route, new Eta[]{null, new Eta(downSec, "")});
    }

    @Test
    public void withoutPriorityTheFastestBusIsFirst() {
        assertEquals("128(3); 508(9); 小36(16); 612(45); 508區(X)", board().ultra(""));
    }

    @Test
    public void withPriorityOtherRoutesAreLabelled() {
        assertEquals("508(9); 小36(16)\n其他路線：128(3); 612(45); 508區(X)", board().ultra(MINE));
    }

    @Test
    public void leaveNowLooksAtEveryRouteWithoutPriority() {
        assertEquals("128", board().leaveNow("", 20).route);
        assertEquals("508", board().leaveNow(MINE, 20).route);
    }

    @Test
    public void tagIsReadAsVersionNumber() {
        assertEquals(19, Updater.parseTag("v1.0.19"));
        assertEquals(0, Updater.parseTag("v2.0"));
        assertEquals(0, Updater.parseTag(null));
    }
}
