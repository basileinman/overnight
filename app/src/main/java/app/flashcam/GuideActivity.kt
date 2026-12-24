package app.flashcam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * "How it works": the first-launch intro and Settings → How it works.
 * Each page is a short looping animation (drawn in code, in the app's own icons and colors)
 * with one line of text. Swipe or tap NEXT.
 */
class GuideActivity : ComponentActivity() {
    companion object { const val EXTRA_FROM_SETTINGS = "fromSettings" }

    private data class Page(val scene: GuideStage.Scene, val title: String, val line: String)

    private val pages = listOf(
        Page(GuideStage.Scene.TAP, "OVERNIGHT", "Tap anywhere to shoot. The flash fires the instant you tap."),
        Page(GuideStage.Scene.EXPOSURE, "EXPOSURE", "Hold the viewfinder, then slide up or down."),
        Page(GuideStage.Scene.MODES, "SHOT MODES", "One frame, a burst of five, or two taps layered into one."),
        Page(GuideStage.Scene.EFFECTS, "BLUR  ·  DRAG", "Blur smears the edges. Drag catches real light trails, then flashes."),
        Page(GuideStage.Scene.NIGHT_DAY, "NIGHT  /  DAY", "Night fires the flash, day doesn't. It switches with the light."),
        Page(GuideStage.Scene.ROLLS, "ROLLS", "Shots stay hidden until the roll develops at 8 AM."),
    )

    private lateinit var pager: ViewPager2
    private lateinit var dots: TextView
    private lateinit var next: TextView
    private fun dp(v: Int) = Ui.dpi(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fromSettings = intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(Ui.text(this, if (fromSettings) "CLOSE" else "SKIP", Ui.BUTTON, Ui.DIM).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setOnClickListener { done() }
        })
        root.addView(top)

        pager = ViewPager2(this).apply {
            adapter = Adapter()
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) = refresh()
            })
        }
        root.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(12), dp(24), dp(24))
        }
        dots = Ui.text(this, "", Ui.SMALL, Ui.DIM)
        next = Ui.text(this, "NEXT", Ui.BUTTON, Ui.ORANGE).apply {
            gravity = Gravity.CENTER
            setPadding(dp(26), dp(14), dp(26), dp(14))
            background = Ui.button(this@GuideActivity, true)
            setOnClickListener {
                if (pager.currentItem < pages.size - 1) pager.currentItem = pager.currentItem + 1 else done()
            }
        }
        bottom.addView(dots, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(next)
        root.addView(bottom)

        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, b.top, 0, b.bottom); insets
        }
        refresh()
    }

    private fun refresh() {
        val i = pager.currentItem
        dots.text = pages.indices.joinToString("  ") { if (it == i) "●" else "○" }
        val last = i == pages.size - 1
        next.text = when {
            !last -> "NEXT"
            intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false) -> "DONE"
            else -> "START SHOOTING"
        }
    }

    private fun done() {
        Settings.setIntroSeen(this, true)
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private inner class VH(v: View, val stage: GuideStage, val title: TextView, val line: TextView) : RecyclerView.ViewHolder(v)

    private inner class Adapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = pages.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val col = LinearLayout(this@GuideActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = ViewGroup.LayoutParams(-1, -1)
                setPadding(dp(28), 0, dp(28), 0)
            }
            val stage = GuideStage(this@GuideActivity)
            val title = Ui.text(this@GuideActivity, "", Ui.TITLE + 2f, Ui.ORANGE)
            val line = Ui.body(this@GuideActivity, "", 14f, Ui.SOFT).apply { setPadding(0, dp(10), 0, 0) }
            col.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            col.addView(title, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
            col.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            return VH(col, stage, title, line)
        }
        override fun onBindViewHolder(h: VH, position: Int) {
            val p = pages[position]
            h.stage.scene = p.scene
            h.title.text = p.title
            h.line.text = p.line
        }
    }
}

/** One looping, code-drawn animation. Time runs while the view is on screen. */
class GuideStage(ctx: Context) : View(ctx) {
    enum class Scene(val loopMs: Long) { TAP(2800), EXPOSURE(3200), MODES(4200), EFFECTS(4600), NIGHT_DAY(4000), ROLLS(5200) }

    var scene = Scene.TAP
        set(v) { field = v; start = android.os.SystemClock.uptimeMillis(); invalidate() }
    private var start = android.os.SystemClock.uptimeMillis()
    private val d = resources.displayMetrics.density

    private val ORANGE = Ui.ORANGE
    private val CREAM = 0xFFFFF1E2.toInt()
    private val SKIN = 0xFFE9B48F.toInt()
    private val SHADOW = 0xFF2A2A2E.toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.MEDIUM; letterSpacing = 0.12f; textAlign = Paint.Align.CENTER }
    private val icons = HashMap<Ui.Icon, Ui.IconDrawable>()

    private fun icon(c: Canvas, i: Ui.Icon, cx: Float, cy: Float, size: Float, color: Int) {
        val dr = icons.getOrPut(i) { Ui.IconDrawable(context, i, color) }
        dr.color = color
        dr.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
        dr.draw(c)
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, sp: Float, color: Int, align: Paint.Align = Paint.Align.CENTER) {
        text.textSize = sp * d; text.color = color; text.textAlign = align
        c.drawText(s, x, y, text)
    }

    private fun clamp01(v: Float) = v.coerceIn(0f, 1f)
    /** 0→1 between a and b (ms). */
    private fun ramp(t: Long, a: Long, b: Long) = clamp01((t - a).toFloat() / (b - a))
    private fun ease(x: Float) = 1f - (1f - x) * (1f - x)
    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
    private fun mix(c1: Int, c2: Int, f: Float): Int {
        val ff = clamp01(f)
        fun ch(s: Int) = ((c1 shr s and 255) + (((c2 shr s and 255) - (c1 shr s and 255)) * ff)).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private fun withAlpha(c: Int, a: Float) = (((c ushr 24) * clamp01(a)).toInt() shl 24) or (c and 0xFFFFFF)

    /** Flash: a quick white pop that fades (a = ms since it fired). */
    private fun flashAlpha(sinceMs: Long) = if (sinceMs < 0) 0f else max(0f, 1f - sinceMs / 260f)

    /** A little night scene inside r: a person (lit by flash or not) and a warm lamp. */
    private fun person(c: Canvas, r: RectF, lit: Float, dx: Float = 0f, alpha: Float = 1f) {
        val cx = r.centerX() + dx; val base = r.bottom
        val headR = r.width() * 0.12f
        fill.color = withAlpha(mix(SHADOW, SKIN, lit), alpha)
        c.drawCircle(cx, base - r.height() * 0.52f, headR, fill)
        fill.color = withAlpha(mix(0xFF1F1F24.toInt(), 0xFFB04A2A.toInt(), lit), alpha)
        c.drawRoundRect(RectF(cx - headR * 1.7f, base - r.height() * 0.38f, cx + headR * 1.7f, base + headR), headR, headR, fill)
    }

    private fun frameBg(c: Canvas, r: RectF, night: Float = 1f) {
        fill.color = mix(0xFF8FB4D8.toInt(), 0xFF0E0E14.toInt(), night)
        c.save(); c.clipRect(r); c.drawRect(r, fill)
    }

    private fun corners(c: Canvas, r: RectF, color: Int = 0x66FFFFFF) {
        line.color = color; line.strokeWidth = 1.2f * d
        val l = 10 * d; val i = 6 * d
        val a = RectF(r.left + i, r.top + i, r.right - i, r.bottom - i)
        c.drawLine(a.left, a.top, a.left + l, a.top, line); c.drawLine(a.left, a.top, a.left, a.top + l, line)
        c.drawLine(a.right, a.top, a.right - l, a.top, line); c.drawLine(a.right, a.top, a.right, a.top + l, line)
        c.drawLine(a.left, a.bottom, a.left + l, a.bottom, line); c.drawLine(a.left, a.bottom, a.left, a.bottom - l, line)
        c.drawLine(a.right, a.bottom, a.right - l, a.bottom, line); c.drawLine(a.right, a.bottom, a.right, a.bottom - l, line)
    }

    /** Small flash mark on a timeline: a four-point spark. */
    private fun spark(c: Canvas, x: Float, y: Float, size: Float, color: Int) {
        fill.color = color
        val p = Path().apply {
            moveTo(x, y - size); lineTo(x + size * 0.22f, y - size * 0.22f); lineTo(x + size, y)
            lineTo(x + size * 0.22f, y + size * 0.22f); lineTo(x, y + size); lineTo(x - size * 0.22f, y + size * 0.22f)
            lineTo(x - size, y); lineTo(x - size * 0.22f, y - size * 0.22f); close()
        }
        c.drawPath(p, fill)
    }

    /** A 2:3 viewfinder centered in the stage, as tall as fits. */
    private fun mainFrame(scale: Float = 0.86f): RectF {
        val h = height * scale; val w = min(h * 2f / 3f, width * 0.78f); val hh = w * 1.5f
        val cx = width / 2f; val cy = height / 2f
        return RectF(cx - w / 2, cy - hh / 2, cx + w / 2, cy + hh / 2)
    }

    override fun onDraw(c: Canvas) {
        val t = (android.os.SystemClock.uptimeMillis() - start) % scene.loopMs
        when (scene) {
            Scene.TAP -> drawTap(c, t)
            Scene.EXPOSURE -> drawExposure(c, t)
            Scene.MODES -> drawModes(c, t)
            Scene.EFFECTS -> drawEffects(c, t)
            Scene.NIGHT_DAY -> drawNightDay(c, t)
            Scene.ROLLS -> drawRolls(c, t)
        }
        if (isAttachedToWindow) postInvalidateOnAnimation()
    }

    // ---------- scenes ----------

    /** Tap → instant flash → the print drops into the corner thumbnail. */
    private fun drawTap(c: Canvas, t: Long) {
        val r = mainFrame(0.8f)
        val lit = if (t >= 700) 1f else 0f
        val toThumb = ease(ramp(t, 1100, 1800))
        // the print shrinks toward the bottom-left
        val thumb = RectF(r.left - 4 * d, r.bottom + 4 * d, r.left + 34 * d, r.bottom + 42 * d)
        val pr = RectF(lerp(r.left, thumb.left, toThumb), lerp(r.top, thumb.top - (thumb.width() * 0.5f), toThumb),
            lerp(r.right, thumb.right, toThumb), lerp(r.bottom, thumb.bottom, toThumb))
        if (t < 1100) {
            frameBg(c, r); person(c, r, lit); c.restore(); corners(c, r)
        } else {
            line.color = 0x33FFFFFF; line.strokeWidth = 1f * d
            c.drawRoundRect(r, 4 * d, 4 * d, line)
            frameBg(c, pr); person(c, pr, 1f); c.restore()
        }
        // finger tap ripple
        if (t in 300..760) {
            val f = ramp(t, 300, 760)
            line.color = withAlpha(Color.WHITE, 1f - f); line.strokeWidth = 2 * d
            c.drawCircle(r.centerX(), r.centerY() + r.height() * 0.1f, 10 * d + f * 30 * d, line)
            fill.color = withAlpha(Color.WHITE, 0.5f * (1f - f))
            c.drawCircle(r.centerX(), r.centerY() + r.height() * 0.1f, 9 * d, fill)
        }
        val fa = flashAlpha(t - 700)
        if (fa > 0) { fill.color = withAlpha(Color.WHITE, fa * 0.9f); c.drawRect(r, fill) }
        if (t in 650..1300) label(c, "0 ms", r.centerX(), r.top - 10 * d, 11f, withAlpha(ORANGE, 1f - ramp(t, 1000, 1300)))
    }

    /** Hold and slide: the ruler moves and the shot brightens or darkens. */
    private fun drawExposure(c: Canvas, t: Long) {
        val r = mainFrame(0.84f)
        val ph = (t.toFloat() / scene.loopMs) * 2f * PI.toFloat()
        val ev = sin(ph) * 2f   // -2..+2
        frameBg(c, r, 1f)
        person(c, r, 0.55f + ev * 0.22f)
        // brightness wash
        fill.color = if (ev > 0) withAlpha(Color.WHITE, ev * 0.12f) else withAlpha(Color.BLACK, -ev * 0.22f)
        c.drawRect(r, fill)
        c.restore(); corners(c, r)
        // ruler on the left
        val x = r.left + 18 * d
        line.strokeWidth = 1.2f * d
        for (i in -6..6) {
            val y = r.centerY() - (i * 3f / 6f - ev * 0.5f) * r.height() * 0.28f
            if (y < r.top + 10 * d || y > r.bottom - 10 * d) continue
            line.color = if (i == 0) ORANGE else 0x88FFFFFF.toInt()
            c.drawLine(x, y, x + if (i % 2 == 0) 14 * d else 8 * d, y, line)
        }
        line.color = ORANGE; line.strokeWidth = 2 * d
        c.drawLine(x - 4 * d, r.centerY(), x + 20 * d, r.centerY(), line)
        // finger
        fill.color = 0x55FFFFFF
        c.drawCircle(r.centerX() + r.width() * 0.22f, r.centerY() - ev * r.height() * 0.12f, 14 * d, fill)
        label(c, (if (ev >= 0) "+" else "") + "%.1f EV".format(ev), r.centerX(), r.top + 26 * d, 13f, ORANGE)
    }

    /** SINGLE / BURST / DOUBLE: a timeline with flash marks, and what you get. */
    private fun drawModes(c: Canvas, t: Long) {
        val rows = listOf(Ui.Icon.SINGLE, Ui.Icon.BURST, Ui.Icon.DOUBLE)
        val names = listOf("SINGLE", "BURST ×5", "DOUBLE")
        val flashes = listOf(listOf(0.12f), listOf(0.12f, 0.27f, 0.42f, 0.57f, 0.72f), listOf(0.15f, 0.62f))
        val play = ramp(t, 200, 2600)
        val rowH = height / 3f
        for ((i, ic) in rows.withIndex()) {
            val cy = rowH * i + rowH / 2f
            icon(c, ic, 22 * d, cy - 8 * d, 26 * d, ORANGE)
            label(c, names[i], 22 * d, cy + 18 * d, 8.5f, Ui.DIM)
            // timeline
            val x0 = 52 * d; val x1 = width * 0.56f
            line.color = 0x33FFFFFF; line.strokeWidth = 1.5f * d
            c.drawLine(x0, cy, x1, cy, line)
            val px = lerp(x0, x1, play)
            line.color = 0x66FFFFFF; c.drawLine(x0, cy, px, cy, line)
            var fired = 0
            for (f in flashes[i]) {
                val fx = lerp(x0, x1, f)
                val since = ((play - f) * 2400).toLong()
                if (play >= f) fired++
                val glow = if (since in 0..300) 1f - since / 300f else 0f
                spark(c, fx, cy, (4 + 5 * glow) * d, if (play >= f) mix(ORANGE, CREAM, glow) else 0x44FFFFFF)
                if (i == 2 && since in 0..400) {   // DOUBLE: show the tap
                    line.color = withAlpha(Color.WHITE, 1f - since / 400f); line.strokeWidth = 1.5f * d
                    c.drawCircle(fx, cy - 14 * d, 5 * d + since / 400f * 8 * d, line)
                }
            }
            // result on the right
            val fw = min(rowH * 0.42f, width * 0.17f); val fh = fw * 1.5f
            val rx = width * 0.62f; val top = cy - fh / 2
            when (i) {
                0 -> if (fired > 0) photo(c, RectF(rx, top, rx + fw, top + fh), 1f, ease(ramp(((play - 0.12f) * 2400).toLong(), 0, 250)))
                1 -> for (k in 0 until fired) {
                    val o = k * fw * 0.2f
                    photo(c, RectF(rx + o, top + k * 2 * d, rx + o + fw, top + fh + k * 2 * d), 1f, 1f, dx = (k - 2) * 2f * d)
                }
                2 -> {
                    if (fired >= 1) {
                        // two exposures slide together into one frame
                        val merge = if (fired >= 2) ease(ramp(((play - 0.62f) * 2400).toLong(), 0, 600)) else 0f
                        val off = lerp(fw * 0.55f, 0f, merge)
                        photo(c, RectF(rx, top, rx + fw, top + fh), if (fired >= 2) 0.65f else 1f, 1f, dx = -fw * 0.12f)
                        if (fired >= 2) photo(c, RectF(rx + off, top, rx + off + fw, top + fh), 0.65f, 1f, dx = fw * 0.12f)
                    }
                }
            }
        }
    }

    /** A small print: cream border, night scene with a flash-lit person. */
    private fun photo(c: Canvas, r: RectF, alpha: Float, appear: Float, dx: Float = 0f) {
        if (appear <= 0f) return
        val s = 0.85f + 0.15f * appear
        val rr = RectF(r.centerX() - r.width() / 2 * s, r.centerY() - r.height() / 2 * s, r.centerX() + r.width() / 2 * s, r.centerY() + r.height() / 2 * s)
        fill.color = withAlpha(CREAM, alpha * appear); c.drawRect(rr, fill)
        val b = rr.width() * 0.07f
        val img = RectF(rr.left + b, rr.top + b, rr.right - b, rr.bottom - b * 2.2f)
        fill.color = withAlpha(0xFF101016.toInt(), alpha * appear); c.drawRect(img, fill)
        c.save(); c.clipRect(img); person(c, img, 1f, dx, alpha * appear); c.restore()
    }

    /** BLUR (smear added after an instant flash) vs DRAG (1/5 s trail, then the flash at the end). */
    private fun drawEffects(c: Canvas, t: Long) {
        val gap = 14 * d
        val fw = min((width - gap * 3) / 2f, (height - 120 * d) / 1.5f)
        val fh = fw * 1.5f
        val top = 40 * d
        val left = RectF(width / 2f - gap / 2 - fw, top, width / 2f - gap / 2, top + fh)
        val right = RectF(width / 2f + gap / 2, top, width / 2f + gap / 2 + fw, top + fh)
        icon(c, Ui.Icon.BLUR, left.centerX() - 22 * d, top - 18 * d, 22 * d, ORANGE)
        label(c, "BLUR", left.centerX() + 10 * d, top - 13 * d, 10f, Ui.SOFT)
        icon(c, Ui.Icon.DRAG, right.centerX() - 22 * d, top - 18 * d, 22 * d, ORANGE)
        label(c, "DRAG", right.centerX() + 10 * d, top - 13 * d, 10f, Ui.SOFT)

        // --- BLUR: flash at 400ms, smear grows 700-1500ms ---
        val bLit = if (t >= 400) 1f else 0f
        val smear = ease(ramp(t, 700, 1500))
        frameBg(c, left)
        if (smear > 0) for (k in 1..6) person(c, left, bLit, dx = k * smear * left.width() * 0.07f, alpha = 0.18f)
        // the center stays sharp
        person(c, left, bLit, alpha = 1f - smear * 0.15f)
        if (smear > 0) {   // smeared edges
            fill.color = withAlpha(0xFF0E0E14.toInt(), 0.0f)
            for (k in 0..5) {
                line.color = withAlpha(0xFFFFE0C0.toInt(), 0.10f * smear); line.strokeWidth = 3 * d
                val y = left.top + left.height() * (0.15f + k * 0.13f)
                c.drawLine(left.left, y, left.left + left.width() * 0.3f * smear, y, line)
                c.drawLine(left.right, y, left.right - left.width() * 0.3f * smear, y, line)
            }
        }
        val fa = flashAlpha(t - 400); if (fa > 0) { fill.color = withAlpha(Color.WHITE, fa * 0.9f); c.drawRect(left, fill) }
        c.restore(); corners(c, left)

        // --- DRAG: shutter open 300-2100 (lamp streaks), flash at the end ---
        val open = ramp(t, 300, 2100)
        val flashed = t >= 2100
        frameBg(c, right)
        val lx0 = right.left + right.width() * 0.12f; val lx1 = right.right - right.width() * 0.12f
        val ly = right.top + right.height() * 0.24f
        val lx = lerp(lx0, lx1, ease(open))
        if (open > 0) {
            line.color = 0xCCFFB060.toInt(); line.strokeWidth = 4 * d
            c.drawLine(lx0, ly, lx, ly + sin(open * 3f) * 6 * d, line)
            line.color = 0x55FF7A1F; line.strokeWidth = 10 * d
            c.drawLine(lx0, ly, lx, ly + sin(open * 3f) * 6 * d, line)
        }
        fill.color = 0xFFFFD9A0.toInt(); c.drawCircle(lx, ly + sin(open * 3f) * 6 * d, 4 * d, fill)
        // the person moves during the exposure: a soft ghost, then frozen sharp by the flash
        val walk = right.width() * 0.10f
        if (!flashed && open > 0) person(c, right, 0.15f, dx = lerp(-walk, walk, open), alpha = 0.55f)
        if (flashed) {
            for (k in 0..4) person(c, right, 0.2f, dx = lerp(-walk, walk, k / 4f), alpha = 0.12f)
            person(c, right, 1f, dx = walk)
        }
        val fa2 = flashAlpha(t - 2100); if (fa2 > 0) { fill.color = withAlpha(Color.WHITE, fa2 * 0.9f); c.drawRect(right, fill) }
        c.restore(); corners(c, right)
        // shutter timeline under DRAG
        val by = right.bottom + 14 * d
        line.color = 0x33FFFFFF; line.strokeWidth = 3 * d
        c.drawLine(right.left, by, right.right, by, line)
        line.color = ORANGE; c.drawLine(right.left, by, lerp(right.left, right.right, open), by, line)
        if (flashed) spark(c, right.right, by, (4 + 5 * fa2) * d, mix(ORANGE, CREAM, fa2))
        label(c, "1/5 s", right.centerX(), by + 16 * d, 9f, Ui.DIM)
        // BLUR timeline: one instant flash
        line.color = 0x33FFFFFF; c.drawLine(left.left, by, left.right, by, line)
        if (t >= 400) spark(c, left.left + 6 * d, by, (4 + 5 * fa) * d, mix(ORANGE, CREAM, fa))
        label(c, "instant", left.centerX(), by + 16 * d, 9f, Ui.DIM)
    }

    /** Light falls → NIGHT (flash pops); light rises → DAY (no flash). */
    private fun drawNightDay(c: Canvas, t: Long) {
        val r = mainFrame(0.8f)
        // night for the first half, day for the second, smooth change between
        val day = clamp01(((sin((t.toFloat() / scene.loopMs) * 2f * PI.toFloat() - PI.toFloat() / 2f) + 1f) / 2f - 0.15f) / 0.7f)
        val night = 1f - day
        frameBg(c, r, night)
        val since = (t % 1000) - 200
        val pop = if (night > 0.6f) flashAlpha(since) else 0f
        person(c, r, max(day * 0.85f, if (night > 0.6f && since >= 0) 1f else 0f))
        if (pop > 0) { fill.color = withAlpha(Color.WHITE, pop * 0.85f); c.drawRect(r, fill) }
        c.restore(); corners(c, r)
        val isNight = night >= 0.5f
        label(c, if (isNight) "NIGHT" else "DAY", r.right - 4 * d, r.top - 14 * d, 13f, if (isNight) ORANGE else Color.WHITE, Paint.Align.RIGHT)
        // light meter
        val mx0 = r.left; val mx1 = r.left + r.width() * 0.45f; val my = r.top - 18 * d
        line.color = 0x33FFFFFF; line.strokeWidth = 3 * d; c.drawLine(mx0, my, mx1, my, line)
        line.color = mix(ORANGE, Color.WHITE, day); c.drawLine(mx0, my, lerp(mx0, mx1, 0.1f + day * 0.9f), my, line)
        if (isNight) spark(c, mx1 + 14 * d, my, (4 + 4 * pop) * d, mix(ORANGE, CREAM, pop))
    }

    /** Frames go onto the roll as hidden negatives, then develop overnight. */
    private fun drawRolls(c: Canvas, t: Long) {
        val n = 6
        val gap = 8 * d
        val fw = min((width - gap * (n + 1)) / n, height * 0.28f)
        val fh = fw * 1.5f
        val total = n * fw + (n - 1) * gap
        val x0 = (width - total) / 2f
        val y0 = height * 0.30f
        val shot = (t / 320L).toInt().coerceAtMost(n)   // one frame every 320 ms
        val night = ramp(t, 2200, 2700); val dev = ease(ramp(t, 3100, 4100))
        label(c, "${min(shot, n)}/36", width / 2f, y0 - 26 * d, 13f, ORANGE)
        for (i in 0 until n) {
            val r = RectF(x0 + i * (fw + gap), y0, x0 + i * (fw + gap) + fw, y0 + fh)
            if (i >= shot) {
                line.color = 0x33FFFFFF; line.strokeWidth = 1f * d; c.drawRect(r, line); continue
            }
            val since = t - i * 320L
            val fa = flashAlpha(since)
            // negative look (light, inverted, soft) → developed print
            val f = dev
            fill.color = mix(0xFFC9D6E8.toInt(), 0xFF101016.toInt(), f); c.drawRect(r, fill)
            c.save(); c.clipRect(r)
            fill.color = mix(0xFF4A6B8F.toInt(), SKIN, f)
            c.drawCircle(r.centerX(), r.bottom - r.height() * 0.5f, r.width() * 0.14f, fill)
            fill.color = mix(0xFF6A88A8.toInt(), 0xFFB04A2A.toInt(), f)
            c.drawRoundRect(RectF(r.centerX() - r.width() * 0.24f, r.bottom - r.height() * 0.36f, r.centerX() + r.width() * 0.24f, r.bottom + 4 * d), 6 * d, 6 * d, fill)
            c.restore()
            if (fa > 0) { fill.color = withAlpha(Color.WHITE, fa * 0.9f); c.drawRect(r, fill) }
        }
        // overnight: moon → 8:00 AM
        val cy = y0 + fh + 46 * d
        if (t > 2200) {
            val sunUp = ramp(t, 2700, 3100)
            fill.color = withAlpha(mix(0xFFCFD8E6.toInt(), ORANGE, sunUp), night)
            c.drawCircle(width / 2f - 40 * d, cy - 4 * d, 8 * d, fill)
            if (sunUp < 1f) { fill.color = withAlpha(Color.BLACK, 1f - sunUp); c.drawCircle(width / 2f - 36 * d, cy - 7 * d, 7 * d, fill) }
            label(c, if (sunUp >= 1f) "8:00 AM" else "OVERNIGHT", width / 2f + 12 * d, cy, 11f, withAlpha(if (sunUp >= 1f) ORANGE else Ui.DIM, night))
        }
    }
}
