package xyz.swoopads.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rewarded unlock contract with gully-offerwall api/src/unlock-ads.ts (POST /v1/unlock/start and its answers). */
class UnlockTest {
    private val base = "https://offers.kre8.fun"
    private val serve = "uls_" + "a".repeat(16)
    private fun ad(extra: String = "", media: String = "https://cdn.example/clip.mp4", seconds: Int = 8, id: String = serve) =
        """{"ad":{"serve":"$id","label":"Ad","test":false,"advertiser":"Emberline","seconds":$seconds,
           "media":{"url":"$media","type":"video/mp4","width":720,"height":1280},
           "endCard":{"headline":"Watch The Glass Orchard","cta":"Get the app","links":{$extra}},"expiresInSec":600},"reason":null}"""

    @Test fun anAdIsRead() {
        val (a, reason) = UnlockContract.parseStart(200, ad(""""android":"$base/v1/unlock/serve/$serve/click?to=android","ios":"$base/v1/unlock/serve/$serve/click?to=ios""""), base, 1000)
        assertNull(reason)
        assertNotNull(a)
        assertEquals(serve, a!!.serve)
        assertEquals("Emberline", a.advertiser)
        assertEquals(8, a.seconds)
        assertTrue(a.linkIsStore)
        assertEquals("$base/v1/unlock/serve/$serve/click?to=android", a.link)
        assertFalse(a.test)
    }

    @Test fun noAdIsAReasonNeverAnError() {
        assertEquals(null to "no_ad", UnlockContract.parseStart(200, """{"ad":null,"reason":"no_ad"}""", base, 0))
        assertEquals(null to "cap_reached", UnlockContract.parseStart(200, """{"ad":null,"reason":"cap_reached"}""", base, 0))
        assertEquals(null to "bad_session", UnlockContract.parseStart(401, """{"error":"x","code":"bad_session"}""", base, 0))
        assertEquals(null to "network", UnlockContract.parseStart(-1, null, base, 0))
        assertEquals(null to "http_503", UnlockContract.parseStart(503, null, base, 0))
        assertEquals(null to "bad_body", UnlockContract.parseStart(200, "<html>", base, 0))
    }

    @Test fun aBadAnswerNeverPlays() {
        // not https, a serve id that is not ours, a clip that is too long
        assertEquals("bad_body", UnlockContract.parseStart(200, ad(media = "http://cdn.example/clip.mp4"), base, 0).second)
        assertEquals("bad_body", UnlockContract.parseStart(200, ad(id = "rws_abcdefgh"), base, 0).second)
        assertEquals("bad_body", UnlockContract.parseStart(200, ad(seconds = 120), base, 0).second)
        // a click link on another host is dropped; the ad still plays without a link
        val (a, _) = UnlockContract.parseStart(200, ad(""""android":"https://evil.example/x""""), base, 0)
        assertNull(a!!.link)
        // a web link when there is no store link
        val (w, _) = UnlockContract.parseStart(200, ad(""""web":"$base/v1/unlock/serve/$serve/click?to=web""""), base, 0)
        assertFalse(w!!.linkIsStore)
        assertNotNull(w.link)
    }

    @Test fun quartersGoInOrderOneAtATime() {
        assertEquals(0, UnlockContract.quarterDue(1000, 8000, 0))
        assertEquals(1, UnlockContract.quarterDue(2000, 8000, 0))
        assertEquals(0, UnlockContract.quarterDue(3000, 8000, 1))
        assertEquals(2, UnlockContract.quarterDue(4100, 8000, 1))
        // a jump ahead still sends the next one only
        assertEquals(1, UnlockContract.quarterDue(7900, 8000, 0))
        assertEquals(3, UnlockContract.quarterDue(7900, 8000, 2))
        assertEquals(0, UnlockContract.quarterDue(8000, 8000, 3))
        assertEquals(0, UnlockContract.quarterDue(500, 0, 0))
    }

    @Test fun sessionsAndBodies() {
        assertTrue(UnlockContract.looksLikeSession("v1." + "a".repeat(40) + "." + "0".repeat(64)))
        assertFalse(UnlockContract.looksLikeSession("v1.short.sig"))
        assertFalse(UnlockContract.looksLikeSession(null))
        assertEquals("""{"quarter":2}""", UnlockContract.progressBody(2))
        assertEquals("""{"inViewMs":8000}""", UnlockContract.completeBody(8000))
        assertEquals("""{"session":"s"}""", UnlockContract.startBody("s"))
    }
}
