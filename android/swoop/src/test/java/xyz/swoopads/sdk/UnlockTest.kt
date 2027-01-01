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

    // MEDIUM 3: what a mediation "load" asks (POST /v1/unlock/available); anything unreadable is "no"
    @Test fun availableIsYesOnlyWhenTheServerSaysSo() {
        assertEquals(true to null, UnlockContract.parseAvailable(200, """{"available":true,"reason":null}"""))
        assertEquals(false to "no_ad", UnlockContract.parseAvailable(200, """{"available":false,"reason":"no_ad"}"""))
        assertEquals(false to "cap_reached", UnlockContract.parseAvailable(200, """{"available":false,"reason":"cap_reached"}"""))
        assertEquals(false to "no_ad", UnlockContract.parseAvailable(200, """{}"""))
        assertEquals(false to "bad_session", UnlockContract.parseAvailable(401, """{"error":"x","code":"bad_session"}"""))
        assertEquals(false to "http_404", UnlockContract.parseAvailable(404, null)) // the format is switched off
        assertEquals(false to "network", UnlockContract.parseAvailable(-1, null))
        assertEquals(false to "bad_body", UnlockContract.parseAvailable(200, "<html>"))
    }

    // MEDIUM 2: a lost progress or finish call is sent again; an answer the server decided on is not
    @Test fun aLostCallIsTriedAgainAFinalAnswerIsNot() {
        assertEquals(800L, UnlockContract.retryDelayMs(-1, null, 3))
        assertEquals(800L, UnlockContract.retryDelayMs(503, null, 1))
        assertEquals(800L, UnlockContract.retryDelayMs(429, "rate_limited", 2))
        assertEquals(400L, UnlockContract.retryDelayMs(422, "too_fast", 2))
        for (f in listOf(200 to null, 400 to null, 401 to "bad_session", 404 to null, 409 to "already_completed", 410 to "expired", 422 to "not_watched", 422 to "not_in_view"))
            assertEquals("$f", -1L, UnlockContract.retryDelayMs(f.first, f.second, 3))
        // and never for ever: the last try is the last
        assertEquals(-1L, UnlockContract.retryDelayMs(-1, null, 0))
        assertEquals(-1L, UnlockContract.retryDelayMs(503, null, 0))
        assertTrue(UnlockContract.TRIES in 2..6)
        assertTrue(UnlockContract.isGone(404) && UnlockContract.isGone(410))
        assertFalse(UnlockContract.isGone(422) || UnlockContract.isGone(-1) || UnlockContract.isGone(200))
    }

    // the last screen says "open" only when the app's server has answered Swoop's message
    @Test fun openIsSaidOnlyWhenTheAppsServerAnswered() {
        assertEquals(Triple("Your episode is open", "Watch The Glass Orchard", "Continue"), UnlockContract.endWords(true, true, "Watch The Glass Orchard"))
        val waiting = UnlockContract.endWords(true, false, "Watch The Glass Orchard")
        assertEquals("Your ad is counted", waiting.first)
        assertFalse("${waiting.first} ${waiting.second}".contains("is open"))
        assertEquals("This view could not be counted", UnlockContract.endWords(false, false, "x").first)
        assertEquals("Back", UnlockContract.endWords(false, true, "x").third)
    }
}
