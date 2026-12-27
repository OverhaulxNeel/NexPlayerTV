package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

/** Group A item 1 guards: name-host SMB play resolution.
 *  Cold-cache play resolves in the background (ensureForVlc)
 *  before new Media; browse-then-play uses the warm cache;
 *  public/invalid answers refuse (playableForVlc null) instead
 *  of reaching libVLC raw; the name stays the persisted
 *  identity; IP hosts are untouched. */
public class TvGroupANameHostTest {

    @Before public void setUp() {
        SmbHostResolver.clear();
        SmbHostResolver.lookup = null;
    }

    @After public void tearDown() {
        SmbHostResolver.clear();
        SmbHostResolver.lookup = null;
    }

    @Test public void coldCachePlayResolvesPrivateName() {
        String uri = "smb://DESKTOP-PC/Movies/a.mkv";
        assertTrue(SmbHostResolver.needsNameResolution(uri));
        assertNull(SmbHostResolver.playableForVlc(uri));
        SmbHostResolver.lookup = name -> "192.168.1.20";
        assertEquals("smb://192.168.1.20/Movies/a.mkv",
                SmbHostResolver.ensureForVlc(uri));
        assertFalse(SmbHostResolver.needsNameResolution(uri));
        assertEquals("smb://192.168.1.20/Movies/a.mkv",
                SmbHostResolver.playableForVlc(uri));
        // Identity stays the name: what libVLC returns maps back.
        assertEquals(uri, SmbHostResolver.fromVlc(
                "smb://192.168.1.20/Movies/a.mkv", uri));
    }

    @Test public void browseThenPlayUsesWarmCacheNoLookup() {
        SmbHostResolver.remember("NAS", "10.0.0.5");
        AtomicInteger calls = new AtomicInteger();
        SmbHostResolver.lookup = name -> { calls.incrementAndGet(); return null; };
        String uri = "smb://nas/Share/ep1.mkv";
        assertFalse(SmbHostResolver.needsNameResolution(uri));
        assertEquals("smb://10.0.0.5/Share/ep1.mkv",
                SmbHostResolver.playableForVlc(uri));
        // Next episode in the same name-host folder: same cache.
        assertEquals("smb://10.0.0.5/Share/ep2.mkv",
                SmbHostResolver.playableForVlc("smb://NAS/Share/ep2.mkv"));
        assertEquals(0, calls.get());
    }

    @Test public void ipHostUnchanged() {
        String uri = "smb://192.168.1.5/Movies/a.mkv";
        assertFalse(SmbHostResolver.needsNameResolution(uri));
        assertEquals(uri, SmbHostResolver.playableForVlc(uri));
        assertEquals(uri, SmbHostResolver.ensureForVlc(uri));
        // Literal IP host as the user added it: untouched.
        String pub = "smb://203.0.113.9/Movies/a.mkv";
        assertEquals(pub, SmbHostResolver.playableForVlc(pub));
        // Non-SMB passes through.
        assertEquals("http://192.168.1.5/v.mp4",
                SmbHostResolver.playableForVlc("http://192.168.1.5/v.mp4"));
        assertEquals("/storage/emulated/0/a.mkv",
                SmbHostResolver.playableForVlc("/storage/emulated/0/a.mkv"));
    }

    @Test public void publicAnswerRefused() {
        SmbHostResolver.lookup = name -> "8.8.8.8";
        String uri = "smb://evil.example/Movies/a.mkv";
        SmbHostResolver.ensureForVlc(uri);
        assertNull(SmbHostResolver.playableForVlc(uri));
    }

    @Test public void unknownNameAndNoLookupRefused() {
        String uri = "smb://NOPE/Movies/a.mkv";
        assertNull(SmbHostResolver.playableForVlc(uri)); // no lookup installed
        SmbHostResolver.lookup = name -> null;
        SmbHostResolver.ensureForVlc(uri);
        assertNull(SmbHostResolver.playableForVlc(uri));
    }

    @Test public void octetAbove255Refused() {
        assertFalse(SmbHostResolver.isPrivateV4("192.168.999.1"));
        assertNull(SmbHostResolver.playableForVlc(
                "smb://192.168.999.1/Movies/a.mkv"));
        SmbHostResolver.lookup = name -> "192.168.999.1";
        String uri = "smb://NAS/Movies/a.mkv";
        SmbHostResolver.ensureForVlc(uri);
        assertNull(SmbHostResolver.playableForVlc(uri));
    }

    @Test public void linkLocalAcceptedPortAndUserinfoPreserved() {
        SmbHostResolver.lookup = name -> "169.254.1.2";
        String uri = "smb://user:pass@NAS:445/Share/a.mkv";
        assertEquals("smb://user:pass@169.254.1.2:445/Share/a.mkv",
                SmbHostResolver.ensureForVlc(uri));
        // Player strips userinfo for the bare Media URI.
        assertEquals("smb://169.254.1.2:445/Share/a.mkv",
                SmbClient.stripCredentials(
                        SmbHostResolver.playableForVlc(uri)));
        assertEquals("smb://169.254.1.2/Share/a.mkv",
                SmbClient.stripCredentials("SMB://user:pass@169.254.1.2/Share/a.mkv"));
    }

    @Test public void cacheBoundedAndStillWorks() {
        for (int i = 0; i < 600; i++) {
            SmbHostResolver.remember("host" + i, "192.168.1.2");
        }
        SmbHostResolver.remember("NAS", "192.168.1.9");
        assertEquals("smb://192.168.1.9/Share/a.mkv",
                SmbHostResolver.playableForVlc("smb://NAS/Share/a.mkv"));
    }
}
