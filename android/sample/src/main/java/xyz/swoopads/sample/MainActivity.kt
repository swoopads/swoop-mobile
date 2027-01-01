package xyz.swoopads.sample

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import xyz.swoopads.sdk.AdSize
import xyz.swoopads.sdk.Swoop
import xyz.swoopads.sdk.SwoopBanner
import xyz.swoopads.sdk.SwoopChoicesView
import xyz.swoopads.sdk.SwoopNative
import xyz.swoopads.sdk.SwoopOptions
import xyz.swoopads.sdk.SwoopUnlock
import xyz.swoopads.sdk.UnlockResult
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Sample: test mode by default (no network). Put your app Spot key in SITE_KEY and set TEST = false to see real units.
 * The banner sits below the first screen on purpose: units open only while off screen, so nothing you see ever moves.
 */
class MainActivity : Activity() {
    private val SITE_KEY = "pk_sample_test"
    private val TEST = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val unlockOn = BuildConfig.UNLOCK_API.startsWith("https://") && BuildConfig.UNLOCK_SITE.startsWith("https://")
        if (unlockOn) Swoop.init(this, SITE_KEY, SwoopOptions(testMode = false, baseUrl = BuildConfig.UNLOCK_API, logging = true))
        else Swoop.init(this, SITE_KEY, SwoopOptions(testMode = TEST, logging = true))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 32, 32, 32) }
        val status = TextView(this).apply { text = "Swoop ${Swoop.VERSION} sample. Test mode: $TEST. Scroll down for the banner." }
        col.addView(status)
        col.addView(Button(this).apply { text = "Earn rewards (offers screen)"; setOnClickListener { Swoop.openOffers(this@MainActivity) } })
        // Rewarded unlock: episode 9 of a made-up show. The ad is one of two ways in; the other is the app's own.
        val unlock = TextView(this).apply { text = if (unlockOn) "Episode 9 is locked." else "Rewarded unlock: build with -PswoopDemoApi and -PswoopDemoSite (docs/rewarded-unlock.md)." }
        col.addView(unlock)
        if (unlockOn) {
            col.addView(Button(this).apply {
                text = "Ad: watch a short ad to open this episode"
                setOnClickListener {
                    unlock.text = "Asking the app's server for a session..."
                    demo("POST", "/api/session", "{\"episode\":\"ep9\"}") { body ->
                        val session = body?.optString("session").orEmpty()
                        SwoopUnlock.load(session) { ad, reason ->
                            if (ad == null) { unlock.text = "No ad right now ($reason). Use coins instead."; return@load }
                            SwoopUnlock.show(this@MainActivity, ad) { r ->
                                when (r) {
                                    // the screen never opens the episode itself: it asks the app's server
                                    is UnlockResult.Completed -> demo("GET", "/api/state", null) { st ->
                                        val open = st?.optJSONArray("open")?.toString().orEmpty().contains("ep9")
                                        unlock.text = if (open) "Episode 9 is open (the server confirmed it)." else "Watched. Waiting for the server to confirm."
                                    }
                                    is UnlockResult.Closed -> unlock.text = "Ad closed. Episode 9 stays locked."
                                    is UnlockResult.Failed -> unlock.text = "The ad could not be counted (${r.reason}). Use coins instead."
                                }
                            }
                        }
                    }
                }
            })
            col.addView(Button(this).apply {
                text = "Use 40 coins (the app's own way in)"
                setOnClickListener { demo("POST", "/api/coins", "{\"episode\":\"ep9\"}") { unlock.text = if (it != null) "Episode 9 is open (coins)." else "The test server did not answer." } }
            })
        }
        col.addView(TextView(this).apply { text = "Screen content.\n".repeat(60) })
        val banner = SwoopBanner(this).apply {
            size = AdSize.BANNER_320x50
            listener = { state, reason -> status.text = "Banner: $state ${reason ?: ""}" }
        }
        col.addView(banner)
        val nativeBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(nativeBox)
        col.addView(TextView(this).apply { text = "More content.\n".repeat(30) })
        setContentView(ScrollView(this).apply { addView(col) })
        banner.load(screen = "feed")
        SwoopNative.load(screen = "feed") { ad ->
            if (ad == null) return@load
            val title = TextView(this).apply { text = "${ad.title}: ${ad.body}" }
            val choices = SwoopChoicesView(this)
            nativeBox.addView(title); nativeBox.addView(choices)
            ad.bind(nativeBox, choices) { nativeBox.removeAllViews() }
        }
    }

    private val viewer = "vw_" + UUID.randomUUID().toString().replace("-", "").take(16)

    /** A call to the made-up app server of the test page (api/scripts/unlock-demo.ts in gully-offerwall). */
    private fun demo(method: String, path: String, json: String?, done: (JSONObject?) -> Unit) {
        thread {
            val out = try {
                val c = URL(BuildConfig.UNLOCK_SITE.trimEnd('/') + path).openConnection() as HttpURLConnection
                c.requestMethod = method
                c.connectTimeout = 5000; c.readTimeout = 5000
                c.setRequestProperty("x-demo-viewer", viewer)
                if (json != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(json.toByteArray()) } }
                if (c.responseCode == 200) JSONObject(c.inputStream.use { String(it.readBytes()) }) else null
            } catch (e: Exception) {
                null
            }
            runOnUiThread { done(out) }
        }
    }
}
