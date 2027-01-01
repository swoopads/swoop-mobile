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

    /** Asks for one ad for a session your server signed. [done] runs on the main thread: an ad, or null and why. */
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
    internal var pending: ((UnlockResult) -> Unit)? = null
    internal var onShown: (() -> Unit)? = null
    internal var onClick: (() -> Unit)? = null

    /** Plays [ad] full screen. Call it only after the viewer chose the ad. [done] runs once, on the main thread. */
    @JvmStatic
    @JvmOverloads
    fun show(context: Context, ad: UnlockAd, onShown: (() -> Unit)? = null, onClick: (() -> Unit)? = null, done: (UnlockResult) -> Unit) {
        if (pending != null) return Swoop.ui { done(UnlockResult.Failed("busy")) }
        if (!isFresh(ad)) return Swoop.ui { done(UnlockResult.Failed("expired")) }
        pendingAd = ad
        pending = done
        this.onShown = onShown
        this.onClick = onClick
        val i = Intent(context, SwoopUnlockActivity::class.java)
        if (context !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(i)
        } catch (e: Exception) {
            finish(UnlockResult.Failed("no_activity"))
        }
    }

    internal fun finish(r: UnlockResult) {
        val p = pending
        pending = null
        pendingAd = null
        onShown = null
        onClick = null
        Swoop.ui { p?.invoke(r) }
    }

    internal fun progress(serve: String, quarter: Int) {
        Swoop.io.execute { Swoop.transport.post(base() + "/v1/unlock/serve/$serve/progress", UnlockContract.progressBody(quarter), Swoop.headers()) }
    }

    /** Runs after every queued quarter (one worker thread, in order). @return null = counted, else the reason. */
    internal fun complete(serve: String, inViewMs: Long, done: (String?) -> Unit) {
        Swoop.io.execute {
            val (code, body) = Swoop.transport.post(base() + "/v1/unlock/serve/$serve/complete", UnlockContract.completeBody(inViewMs), Swoop.headers())
            val text = body?.let { String(it) }
            val ok = code == 200 && try { JSONObject(text ?: "").optBoolean("completed") } catch (e: Exception) { false }
            Swoop.ui { done(if (ok) null else (UnlockContract.errorCode(text) ?: if (code == -1) "network" else "http_$code")) }
        }
    }
}
