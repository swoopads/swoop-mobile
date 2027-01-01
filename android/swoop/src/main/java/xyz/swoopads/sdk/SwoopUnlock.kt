package xyz.swoopads.sdk

import android.app.Activity
import android.content.Context
import android.content.Intent
import org.json.JSONObject

/**
 * Rewarded unlock: the viewer picks "Watch a short ad to open this episode", next to the app's own way in.
 *
 * The app's SERVER signs a short session (viewer, episode) with the partner secret; the app never holds that secret.
 * After a finished view Swoop's server tells the app's server with a signed message. What this SDK reports is a hint for
 * the screen, never proof: ask your server whether the episode is open.
 *
 *   SwoopUnlock.load(session) { ad, reason ->
 *       if (ad == null) showYourOwnWayIn(reason)            // no_ad, cap_reached, not_eligible, network ...
 *       else SwoopUnlock.show(activity, ad) { result -> if (result is UnlockResult.Completed) askYourServer() }
 *   }
 *
 * [SwoopUnlock.load] starts the ad on Swoop's server (its clock runs from then, and money is set aside for it), so call
 * it when the viewer has chosen the ad, not before. To know beforehand whether there is an ad, ask
 * [SwoopUnlock.available]: it starts nothing.
 */
class UnlockAd internal constructor(
    val serve: String,
    val advertiser: String,
    val seconds: Int,
    internal val mediaUrl: String,
    val headline: String,
    val cta: String,
    /** The store or web link of the end card, through Swoop's click counter. Null = none for Android. */
    internal val link: String?,
    internal val linkIsStore: Boolean,
    val test: Boolean,
    internal val loadedAtMs: Long,
)

sealed class UnlockResult {
    /** Watched to the end and counted by Swoop's server. Ask YOUR server before opening anything. */
    data class Completed(val serve: String) : UnlockResult()
    /** The viewer closed the ad early. Nothing opens, nothing is lost. */
    object Closed : UnlockResult()
    /** The clip or the network failed, or the view could not be counted ([reason] is the server's code). */
    data class Failed(val reason: String) : UnlockResult()
}

object UnlockContract {
    private val SERVE_ID = Regex("^uls_[\\w-]{16}$")
    private val SESSION = Regex("^v1\\.[\\w-]{10,1800}\\.[0-9a-f]{64}$")
    /** The server gives an ad 10 minutes; we stop offering it a little sooner. */
    const val MAX_AGE_MS = 9 * 60_000L

    fun looksLikeSession(s: String?) = s != null && SESSION.matches(s)

    fun startBody(session: String) = JSONObject().put("session", session).toString()
    fun progressBody(quarter: Int) = JSONObject().put("quarter", quarter).toString()
    fun completeBody(inViewMs: Long) = JSONObject().put("inViewMs", inViewMs).toString()

    /** The answer of POST /v1/unlock/available: is there an ad, and if not, why. Anything unreadable is "no". */
    fun parseAvailable(code: Int, json: String?): Pair<Boolean, String?> {
        if (code != 200 || json == null) return false to (errorCode(json) ?: if (code == -1) "network" else "http_$code")
        return try {
            val o = JSONObject(json)
            if (o.optBoolean("available")) true to null
            else false to (o.optString("reason").takeIf { it.isNotEmpty() && it != "null" } ?: "no_ad")
        } catch (e: Exception) {
            false to "bad_body"
        }
    }

    /** Tries of one progress or finish call (the first one included). */
    const val TRIES = 4

    /**
     * How long to wait before the same call is sent again, or -1 = do not send it again. A lost call (no answer), a server
     * error and "too many calls" are tried again; so is "too soon" (our clock is a little ahead of the server's). Every
     * other answer is final: the server has decided.
     */
    fun retryDelayMs(code: Int, errorCode: String?, triesLeft: Int): Long = when {
        triesLeft <= 0 -> -1
        code == 422 && errorCode == "too_fast" -> 400
        code == -1 || code >= 500 || code == 429 -> 800
        else -> -1
    }

    /** This ad is gone on the server (unknown or expired): nothing more is sent for it. */
    fun isGone(code: Int) = code == 404 || code == 410

    /**
     * What the last screen says. "Your episode is open" only when the app's server has answered Swoop's message; before
     * that the view is counted and the episode is on its way, and saying it is open would be untrue.
     */
    fun endWords(counted: Boolean, delivered: Boolean, headline: String): Triple<String, String, String> = when {
        !counted -> Triple("This view could not be counted", "Nothing was lost. Use another way in, or try again later.", "Back")
        delivered -> Triple("Your episode is open", headline, "Continue")
        else -> Triple("Your ad is counted", "Your episode is being opened. This can take a moment.", "Continue")
    }

    /** @return the ad, or null and the reason ("no_ad", "cap_reached", ... or "bad_body"). */
    fun parseStart(code: Int, json: String?, base: String, nowMs: Long): Pair<UnlockAd?, String?> {
        if (code != 200 || json == null) return null to (errorCode(json) ?: if (code == -1) "network" else "http_$code")
        return try {
            val o = JSONObject(json)
            val a = o.optJSONObject("ad") ?: return null to (o.optString("reason").takeIf { it.isNotEmpty() && it != "null" } ?: "no_ad")
            val serve = a.optString("serve")
            val media = a.optJSONObject("media")?.optString("url")
            val seconds = a.optInt("seconds")
            // the clip may sit on a CDN, but only https; the click link is always ours
            val mediaOk = Contract.safeUrl(media, base, false)
            if (!SERVE_ID.matches(serve) || mediaOk == null || seconds !in 6..30) return null to "bad_body"
            val end = a.optJSONObject("endCard")
            val links = end?.optJSONObject("links")
            val store = Contract.safeUrl(links?.optString("android"), base, true)
            val web = Contract.safeUrl(links?.optString("web"), base, true)
            UnlockAd(
                serve, a.optString("advertiser").take(60), seconds, mediaOk,
                end?.optString("headline").orEmpty().take(80), end?.optString("cta").orEmpty().take(30).ifEmpty { "Learn more" },
                store ?: web, store != null, a.optBoolean("test"), nowMs,
            ) to null
        } catch (e: Exception) {
            null to "bad_body"
        }
    }

    fun errorCode(json: String?): String? = try {
        JSONObject(json ?: "").optString("code").takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    /** Which quarter (1..3) is due at [positionMs] of a clip of [durationMs], given the last one sent. 0 = none yet. */
    fun quarterDue(positionMs: Int, durationMs: Int, sent: Int): Int {
        if (durationMs <= 0 || sent >= 3) return 0
        val reached = (positionMs.toLong() * 4 / durationMs).toInt().coerceIn(0, 3)
        return if (reached > sent) sent + 1 else 0
    }
}

object SwoopUnlock {
    /**
     * For mediation (AdMob custom event, AppLovin MAX): the adapter has no session of its own, so the app gives it one.
     * Called with the placement the mediation dashboard holds; answer with a session from YOUR server, or null.
     */
    @JvmStatic
    @Volatile
    var sessionProvider: ((placement: String, done: (session: String?) -> Unit) -> Unit)? = null

    private fun base() = Swoop.options.baseUrl.trimEnd('/')

    /**
     * Is there an ad for this session right now? Starts nothing on the server: no ad is written down, no clock runs, no
     * money is set aside. A hint for showing or hiding your button, and what a mediation adapter asks at "load".
     * [load] decides, and may still answer "no ad" a moment later. [done] runs on the main thread.
     */
    @JvmStatic
    fun available(session: String, done: (available: Boolean, reason: String?) -> Unit) {
        if (!UnlockContract.looksLikeSession(session)) return Swoop.ui { done(false, "bad_session") }
        if (Swoop.options.testMode) return Swoop.ui { done(false, "test_mode") }
        Swoop.io.execute {
            val (code, body) = Swoop.transport.post(base() + "/v1/unlock/available", UnlockContract.startBody(session), Swoop.headers())
            val (ok, reason) = UnlockContract.parseAvailable(code, body?.let { String(it) })
            Swoop.ui { done(ok, reason) }
        }
    }

    /**
     * Starts one ad for a session your server signed: from here the server's clock runs. Call it when the viewer has
     * chosen the ad. [done] runs on the main thread: an ad, or null and why.
     */
    @JvmStatic
    fun load(session: String, done: (ad: UnlockAd?, reason: String?) -> Unit) {
        if (!UnlockContract.looksLikeSession(session)) return Swoop.ui { done(null, "bad_session") }
        if (Swoop.options.testMode) return Swoop.ui { done(null, "test_mode") } // test mode = no network at all
        Swoop.io.execute {
            val (code, body) = Swoop.transport.post(base() + "/v1/unlock/start", UnlockContract.startBody(session), Swoop.headers())
            val (ad, reason) = UnlockContract.parseStart(code, body?.let { String(it) }, Swoop.options.baseUrl, System.currentTimeMillis())
            Swoop.ui { done(ad, reason) }
        }
    }

    /** True while [ad] can still be shown (the server keeps it for 10 minutes). */
    @JvmStatic
    fun isFresh(ad: UnlockAd) = System.currentTimeMillis() - ad.loadedAtMs < UnlockContract.MAX_AGE_MS

    internal var pendingAd: UnlockAd? = null
    internal var pendingSession: String? = null
    internal var pending: ((UnlockResult) -> Unit)? = null
    internal var onShown: (() -> Unit)? = null
    internal var onClick: (() -> Unit)? = null
    /** the ad screen has taken the pending ad (it answers from here on) */
    private var attached = false
    private var showSeq = 0
    /** how long the ad screen has to come up before the show is given up */
    private const val ATTACH_MS = 5_000L

    /** Plays [ad] full screen. Call it only after the viewer chose the ad. [done] runs once, on the main thread. */
    @JvmStatic
    @JvmOverloads
    fun show(context: Context, ad: UnlockAd, onShown: (() -> Unit)? = null, onClick: (() -> Unit)? = null, done: (UnlockResult) -> Unit) {
        if (!isFresh(ad)) return Swoop.ui { done(UnlockResult.Failed("expired")) }
        open(context, ad, null, onShown, onClick, done)
    }

    /**
     * Opens the ad screen for a session and starts the ad there (a spinner until the clip is ready). For mediation, where
     * "load" may run long before "show": the server's clock starts here, at show, not at load. [done] runs once, on the
     * main thread; no ad for the session is [UnlockResult.Failed] with the server's reason, before anything was shown.
     */
    @JvmStatic
    @JvmOverloads
    fun showSession(context: Context, session: String, onShown: (() -> Unit)? = null, onClick: (() -> Unit)? = null, done: (UnlockResult) -> Unit) {
        if (!UnlockContract.looksLikeSession(session)) return Swoop.ui { done(UnlockResult.Failed("bad_session")) }
        if (Swoop.options.testMode) return Swoop.ui { done(UnlockResult.Failed("test_mode")) }
        open(context, null, session, onShown, onClick, done)
    }

    /** Main thread only, like everything that touches the pending show. */
    private fun open(context: Context, ad: UnlockAd?, session: String?, onShown: (() -> Unit)?, onClick: (() -> Unit)?, done: (UnlockResult) -> Unit) {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return Swoop.ui { open(context, ad, session, onShown, onClick, done) }
        if (pending != null) return Swoop.ui { done(UnlockResult.Failed("busy")) }
        pendingAd = ad
        pendingSession = session
        pending = done
        this.onShown = onShown
        this.onClick = onClick
        attached = false
        val seq = ++showSeq
        val i = Intent(context, SwoopUnlockActivity::class.java)
        if (context !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(i)
        } catch (e: Exception) {
            return finish(UnlockResult.Failed("no_activity"))
        }
        // the system may drop the start without an error (the app is in the background): then this show must not stay
        // "pending" for ever and answer every later one with "busy"
        Swoop.main.postDelayed({ if (seq == showSeq && pending != null && !attached) finish(UnlockResult.Failed("not_shown")) }, ATTACH_MS)
    }

    /** The ad screen takes the pending show: the ad, or the session to start one with. Null = there is none (any more). */
    internal fun attach(): Pair<UnlockAd?, String?>? {
        if (pending == null || attached) return null
        attached = true
        return pendingAd to pendingSession
    }

    internal fun finish(r: UnlockResult) {
        val p = pending
        pending = null
        pendingAd = null
        pendingSession = null
        onShown = null
        onClick = null
        attached = false
        Swoop.ui { p?.invoke(r) }
    }

    /** The calls of one ad go one at a time, in order, each waiting for its answer, away from the SDK's other traffic. */
    private val reports = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "swoop-unlock").apply { isDaemon = true } }
    @Volatile private var gone: String? = null

    /** One call, tried again while [UnlockContract.retryDelayMs] says so. Worker thread. */
    private fun send(url: String, body: String): Pair<Int, String?> {
        var left = UnlockContract.TRIES
        while (true) {
            left--
            val (code, bytes) = Swoop.transport.post(url, body, Swoop.headers())
            val text = bytes?.let { String(it) }
            val wait = UnlockContract.retryDelayMs(code, UnlockContract.errorCode(text), left)
            if (wait < 0) return code to text
            try { Thread.sleep(wait) } catch (e: InterruptedException) { return code to text }
        }
    }

    internal fun progress(serve: String, quarter: Int) {
        reports.execute {
            if (gone == serve) return@execute
            val (code, _) = send(base() + "/v1/unlock/serve/$serve/progress", UnlockContract.progressBody(quarter))
            if (UnlockContract.isGone(code)) gone = serve
        }
    }

    /** Runs after every queued quarter (one worker thread, in order). [done]: null = counted, else the reason; and whether the app's server has answered. */
    internal fun complete(serve: String, inViewMs: Long, done: (reason: String?, delivered: Boolean) -> Unit) {
        reports.execute {
            val (code, text) = send(base() + "/v1/unlock/serve/$serve/complete", UnlockContract.completeBody(inViewMs))
            val o = try { JSONObject(text ?: "") } catch (e: Exception) { null }
            val ok = code == 200 && o?.optBoolean("completed") == true
            Swoop.ui { done(if (ok) null else (UnlockContract.errorCode(text) ?: if (code == -1) "network" else "http_$code"), ok && o?.optBoolean("delivered") == true) }
        }
    }
}
