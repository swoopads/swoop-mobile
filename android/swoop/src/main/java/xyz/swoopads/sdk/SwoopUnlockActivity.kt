package xyz.swoopads.sdk

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.VideoView

/**
 * Plays one rewarded unlock ad full screen. Labelled "Ad" with the advertiser's name the whole time; Close is there from the
 * first second (closing early opens nothing and costs nothing). Only time the clip plays with this screen in front counts.
 * The quarters and the end are reported as they happen; Swoop's server does the timing and the counting.
 */
class SwoopUnlockActivity : Activity() {
    private companion object {
        const val NAVY = 0xFF0E1030.toInt()
        const val INK = 0xFF14163A.toInt()
        const val PAPER = 0xFFFFF8EF.toInt()
        const val CORAL = 0xFFFF5A36.toInt()
        const val SUN = 0xFFFFC21A.toInt()
        const val MUTED = 0xFFB7BAE6.toInt()
    }

    private lateinit var ad: UnlockAd
    private lateinit var root: FrameLayout
    private lateinit var video: VideoView
    private lateinit var left: TextView
    private lateinit var soundBtn: Button
    private var player: MediaPlayer? = null
    private var muted = false
    private var inViewMs = 0L
    private var lastTick = 0L
    private var sentQuarter = 0
    private var ended = false
    private var closed = false
    private var asking = false
    private var sheetView: View? = null
    private var testLabel: View? = null
    /** set when the end card is up: Back then means its main button */
    private var outcome: UnlockResult? = null
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private val ticker = object : Runnable {
        override fun run() {
            if (ended || closed) return
            val now = SystemClock.elapsedRealtime()
            val playing = try { video.isPlaying } catch (e: Exception) { false }
            if (lastTick > 0 && playing && hasWindowFocus()) inViewMs += now - lastTick
            lastTick = if (playing) now else 0
            val dur = try { video.duration } catch (e: Exception) { 0 }
            val pos = try { video.currentPosition } catch (e: Exception) { 0 }
            if (dur > 0) {
                left.text = "${((dur - pos).coerceAtLeast(0) + 999) / 1000} s"
                val q = UnlockContract.quarterDue(pos, dur, sentQuarter)
                if (q > 0) {
                    sentQuarter = q
                    SwoopUnlock.progress(ad.serve, q)
                }
            }
            video.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val a = SwoopUnlock.pendingAd
        // the system may bring this screen back without its ad (process death): nothing to play, nothing counted
        if (a == null || savedInstanceState != null) return end(UnlockResult.Failed("interrupted"))
        ad = a
        root = FrameLayout(this).apply { setBackgroundColor(NAVY) }
        video = VideoView(this)
        root.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(12), px(8), px(12))
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xE60A0C11.toInt(), 0x000A0C11))
        }
        top.addView(TextView(this).apply {
            text = "Ad"; setTextColor(INK); setBackgroundColor(SUN); typeface = Typeface.DEFAULT_BOLD; textSize = 13f
            setPadding(px(8), px(4), px(8), px(4)); contentDescription = "Advertisement"
        })
        top.addView(TextView(this).apply {
            text = ad.advertiser; setTextColor(PAPER); typeface = Typeface.DEFAULT_BOLD; textSize = 14f; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(px(8), 0, px(8), 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        left = TextView(this).apply { setTextColor(PAPER); typeface = Typeface.DEFAULT_BOLD; textSize = 14f; setPadding(px(8), 0, px(8), 0) }
        top.addView(left)
        soundBtn = flat("Sound off") { toggleSound() }
        top.addView(soundBtn)
        top.addView(flat("Close") { askClose() })
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        if (ad.test) {
            val t = TextView(this).apply {
                text = "Test ad"; setTextColor(INK); setBackgroundColor(0xFF1E9BFF.toInt()); typeface = Typeface.DEFAULT_BOLD; textSize = 13f
                setPadding(px(8), px(4), px(8), px(4))
            }
            testLabel = t
            root.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { setMargins(px(12), 0, 0, px(16)) })
        }
        setContentView(root)

        video.setOnPreparedListener { mp ->
            player = mp
            mp.isLooping = false
            video.start()
            SwoopUnlock.onShown?.invoke()
            video.post(ticker)
        }
        video.setOnCompletionListener { clipEnded() }
        video.setOnErrorListener { _, _, _ -> end(UnlockResult.Failed("media")); true }
        video.setVideoURI(Uri.parse(ad.mediaUrl))
    }

    private fun flat(label: String, onTap: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = label; isAllCaps = false; setTextColor(PAPER); textSize = 14f
        minHeight = px(48); minimumHeight = px(48); minWidth = px(48); minimumWidth = px(48)
        setOnClickListener { onTap() }
    }

    private fun solid(label: String, bg: Int, fg: Int, onTap: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(fg); typeface = Typeface.DEFAULT_BOLD; textSize = 16f
        background = GradientDrawable().apply { setColor(bg); cornerRadius = px(4).toFloat() }
        minHeight = px(52); minimumHeight = px(52); setPadding(px(22), 0, px(22), 0)
        setOnClickListener { onTap() }
    }

    private fun toggleSound() {
        muted = !muted
        try { player?.setVolume(if (muted) 0f else 1f, if (muted) 0f else 1f) } catch (e: Exception) { /* the player is gone */ }
        soundBtn.text = if (muted) "Sound on" else "Sound off"
    }

    private fun askClose() {
        if (ended) return // the end card has its own Continue
        if (asking) return
        asking = true
        try { video.pause() } catch (e: Exception) { /* not started */ }
        AlertDialog.Builder(this)
            .setTitle("Close the ad?")
            .setMessage("The episode opens after the ad ends. You can also close and use another way in.")
            .setPositiveButton("Keep watching") { _, _ -> asking = false; if (!ended && !closed) video.start() }
            .setNegativeButton("Close the ad") { _, _ -> end(UnlockResult.Closed) }
            .setOnCancelListener { asking = false; if (!ended && !closed) video.start() }
            .show()
    }

    private fun clipEnded() {
        if (ended || closed) return
        ended = true
        left.text = "0 s"
        // any quarter the ticker did not reach yet (a 200 ms tick can miss the last one) goes first, in order
        while (sentQuarter < 3) SwoopUnlock.progress(ad.serve, ++sentQuarter)
        val wait = sheet()
        wait.addView(ProgressBar(this))
        SwoopUnlock.complete(ad.serve, inViewMs) { reason -> if (!closed) endCard(reason) }
    }

    private fun sheet(): LinearLayout {
        sheetView?.let { root.removeView(it) }
        testLabel?.let { root.removeView(it) }
        val s = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFA0E1030.toInt())
            setPadding(px(24), px(76), px(24), px(24))
            isClickable = true
        }
        sheetView = s
        root.addView(s, 1, FrameLayout.LayoutParams(-1, -1)) // under the top bar, over the clip
        return s
    }

    private fun endCard(reason: String?) {
        val s = sheet()
        val counted = reason == null
        fun gap(h: Int) = View(this).also { s.addView(it, LinearLayout.LayoutParams(1, px(h))) }
        s.addView(TextView(this).apply {
            text = if (counted) "Your episode is open" else "This view could not be counted"
            setTextColor(PAPER); typeface = Typeface.DEFAULT_BOLD; textSize = 24f; gravity = Gravity.CENTER
        })
        gap(8)
        s.addView(TextView(this).apply {
            text = if (counted) ad.headline else "Nothing was lost. Use another way in, or try again later."
            setTextColor(MUTED); textSize = 15f; gravity = Gravity.CENTER
        })
        gap(20)
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val result = if (counted) UnlockResult.Completed(ad.serve) else UnlockResult.Failed(reason ?: "not_counted")
        outcome = result
        s.addView(solid(if (counted) "Continue" else "Back", CORAL, INK) { end(result) }, LinearLayout.LayoutParams(wrap, wrap))
        val link = ad.link
        if (counted && link != null) {
            gap(12)
            s.addView(solid(if (ad.linkIsStore) "Get it on Google Play" else ad.cta, PAPER, INK) {
                SwoopUnlock.onClick?.invoke()
                Swoop.openExternal(this, link)
            }, LinearLayout.LayoutParams(wrap, wrap))
        }
    }

    private fun end(r: UnlockResult) {
        if (closed) return
        closed = true
        SwoopUnlock.finish(r)
        if (!isFinishing) finish()
    }

    override fun onPause() {
        super.onPause()
        lastTick = 0 // time in the background never counts
        if (::video.isInitialized && !ended) try { video.pause() } catch (e: Exception) { /* not started */ }
    }

    override fun onResume() {
        super.onResume()
        if (::video.isInitialized && player != null && !ended && !closed && !asking) video.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        // swiped away or finished by the system: the app still gets exactly one answer
        if (!closed) {
            closed = true
            SwoopUnlock.finish(outcome ?: if (ended) UnlockResult.Failed("interrupted") else UnlockResult.Closed)
        }
    }

    @Deprecated("Back asks before closing") override fun onBackPressed() {
        val o = outcome
        if (o != null) return end(o)
        if (ended) return // the view is being counted: a moment, then the end card
        askClose()
    }
}
