package com.ronimus.marquee

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import coil.imageLoader
import coil.request.Disposable
import coil.request.ImageRequest
import com.ronimus.marquee.data.forProfile
import com.ronimus.marquee.model.Title

/**
 * Marquee's screensaver: the library's backdrops, slowly drifting and crossfading, with the title and
 * year. Chosen in the TV's settings (Device Preferences → Screen saver). It reads the saved library
 * only, so it never touches the NAS beyond loading artwork (cached by Coil).
 */
class MarqueeDream : DreamService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var images: Array<ImageView>
    private lateinit var titleView: TextView
    private lateinit var lineView: TextView
    private lateinit var caption: View
    private var front = 0
    private var queue: List<Title> = emptyList()
    private var next = 0
    private var pending: Disposable? = null
    private var drift: AnimatorSet? = null

    private val advance = object : Runnable {
        override fun run() {
            showNext()
            handler.postDelayed(this, SLIDE_MS)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = true

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        images = Array(2) {
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = 0f
                root.addView(this, FrameLayout.LayoutParams(-1, -1))
            }
        }
        // Darken the bottom-left so the caption reads on any picture.
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0x00000000))
        }, FrameLayout.LayoutParams(-1, dp(320), Gravity.BOTTOM))

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleView = TextView(this).apply {
            setTextColor(Color.WHITE); setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f); typeface = Typeface.DEFAULT_BOLD
            maxLines = 2; setShadowLayer(12f, 0f, 2f, Color.BLACK)
        }
        lineView = TextView(this).apply {
            setTextColor(0xFFDDDDDD.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); setShadowLayer(8f, 0f, 1f, Color.BLACK)
        }
        box.addView(titleView); box.addView(lineView)
        caption = box
        root.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(64), 0, dp(64), dp(56))
        })
        root.addView(TextClock(this).apply {
            setTextColor(0xE6FFFFFF.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f); setShadowLayer(8f, 0f, 1f, Color.BLACK)
        }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(40), dp(64), 0) })
        setContentView(root)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        val container = (application as MarqueeApp).container
        val hidden = container.userState.state.value
        // A kids profile's screensaver shows only what that profile may watch.
        queue = container.library.library.value.forProfile(container.settings.current.currentProfile).titles
            .filter { !hidden.isHidden(it.id) && landscape(it) != null }
            .shuffled()
        next = 0
        if (queue.isEmpty()) {
            titleView.text = "Marquee"
            lineView.text = "Scan your library to see it here"
            return
        }
        handler.post(advance)
    }

    override fun onDreamingStopped() {
        handler.removeCallbacks(advance)
        pending?.dispose()
        drift?.cancel()
        super.onDreamingStopped()
    }

    /** Only true backdrops: a poster stretched across a TV looks poor. */
    private fun landscape(t: Title): String? = t.meta?.userBackdrop ?: t.localBackdrop ?: com.ronimus.marquee.data.TmdbImages.backdrop(t.meta?.backdrop, tv = true)

    private fun showNext() {
        if (queue.isEmpty()) return
        val t = queue[next % queue.size]
        next++
        val url = landscape(t) ?: return
        pending?.dispose()
        pending = imageLoader.enqueue(
            ImageRequest.Builder(this).data(url).size(1920, 1080)
                .target(onSuccess = { d -> crossfadeTo(d, t) }) // a failed image just waits for the next slide
                .build(),
        )
    }

    private fun crossfadeTo(drawable: android.graphics.drawable.Drawable, t: Title) {
        val incoming = images[1 - front]
        val outgoing = images[front]
        front = 1 - front
        incoming.setImageDrawable(drawable)
        incoming.scaleX = 1f; incoming.scaleY = 1f; incoming.translationX = 0f
        // Ken Burns drift: a slow zoom and pan for the whole time the picture is up.
        drift?.cancel()
        val dir = if (next % 2 == 0) 1f else -1f
        drift = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(incoming, View.SCALE_X, 1f, 1.08f),
                ObjectAnimator.ofFloat(incoming, View.SCALE_Y, 1f, 1.08f),
                ObjectAnimator.ofFloat(incoming, View.TRANSLATION_X, 0f, dir * dp(40)),
            )
            duration = SLIDE_MS + FADE_MS
            interpolator = LinearInterpolator()
            start()
        }
        incoming.animate().alpha(1f).setDuration(FADE_MS).start()
        outgoing.animate().alpha(0f).setDuration(FADE_MS).start()
        caption.animate().alpha(0f).setDuration(FADE_MS / 2).withEndAction {
            titleView.text = t.displayTitle
            lineView.text = listOfNotNull(t.displayYear?.toString(), t.meta?.genres?.take(2)?.joinToString(" · ")?.ifBlank { null })
                .joinToString("  ·  ")
            caption.animate().alpha(1f).setDuration(FADE_MS / 2).start()
        }.start()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val SLIDE_MS = 12_000L
        private const val FADE_MS = 1_500L
    }
}
