package app.flashcam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The "How it works" animations, drawn in code (no image files).
 * Every frame is a tiny Overnight photo: a night scene with soft bokeh lights and a
 * head-and-shoulders silhouette that the flash lights up, with grain over it.
 */
class GuideStage(ctx: Context) : View(ctx) {
    enum class Scene(val loopMs: Long) { TAP(3400), EXPOSURE(3800), MODES(4600), EFFECTS(5000), NIGHT_DAY(4600), ROLLS(6600) }

    var scene = Scene.TAP
        set(v) { field = v; start = SystemClock.uptimeMillis(); invalidate() }
    private var start = SystemClock.uptimeMillis()
    private val d = resources.displayMetrics.density

    private val ORANGE = Ui.ORANGE
    private val CREAM = 0xFFF3EADC.toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grad = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.MEDIUM; letterSpacing = 0.12f }
    private val led = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Albums.ledFont(ctx) }
    private val icons = HashMap<Ui.Icon, Ui.IconDrawable>()

    /** Film grain: a small tile of random specks, repeated. */
    private val grain: Paint by lazy {
        val n = 96
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val rnd = java.util.Random(7)
        val px = IntArray(n * n) {
            val v = rnd.nextGaussian()
            if (v > 0) Color.argb((v * 22).toInt().coerceIn(0, 60), 255, 240, 220)
            else Color.argb((-v * 30).toInt().coerceIn(0, 80), 0, 0, 0)
        }
        b.setPixels(px, 0, n, 0, 0, n, n)
        Paint().apply { shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    override fun onDraw(c: Canvas) {
        val t = (SystemClock.uptimeMillis() - start) % scene.loopMs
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

    // ---------- math ----------

    private fun clamp01(v: Float) = v.coerceIn(0f, 1f)
    private fun ramp(t: Long, a: Long, b: Long) = clamp01((t - a).toFloat() / (b - a))
    private fun easeOut(x: Float) = 1f - (1f - x) * (1f - x) * (1f - x)
    private fun easeInOut(x: Float) = if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).let { it * it * it } / 2
    /** Slight overshoot, for things that pop in. */
    private fun back(x: Float): Float { val c1 = 1.7f; val c3 = c1 + 1; return 1 + c3 * (x - 1) * (x - 1) * (x - 1) + c1 * (x - 1) * (x - 1) }
    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f
    private fun mix(c1: Int, c2: Int, f: Float): Int {
        val ff = clamp01(f)
        fun ch(s: Int) = ((c1 shr s and 255) + (((c2 shr s and 255) - (c1 shr s and 255)) * ff)).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
    private fun alpha(c: Int, a: Float) = (((c ushr 24) * clamp01(a)).toInt() shl 24) or (c and 0xFFFFFF)
    /** Flash brightness, ms after it fired. */
    private fun flashA(since: Long) = if (since < 0) 0f else max(0f, 1f - since / 340f).let { it * it }

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shotCache = HashMap<String, Bitmap>()

    /** The photo drawn once into a bitmap (for effects that draw it many times). */
    private fun cachedShot(w: Int, h: Int, lit: Float): Bitmap = shotCache.getOrPut("$w:$h:$lit") {
        val b = Bitmap.createBitmap(max(1, w), max(1, h), Bitmap.Config.ARGB_8888)
        shot(Canvas(b), RectF(0f, 0f, w.toFloat(), h.toFloat()), lit, grainOn = false)
        b
    }

    // ---------- the tiny photo ----------

    private data class Light(val x: Float, val y: Float, val r: Float, val color: Int)
    private val lights = listOf(
        Light(0.16f, 0.20f, 0.16f, 0xFFFF9A3C.toInt()), Light(0.80f, 0.14f, 0.12f, 0xFF4FD1C5.toInt()),
        Light(0.66f, 0.34f, 0.09f, 0xFFFFC46B.toInt()), Light(0.08f, 0.52f, 0.11f, 0xFFE0457B.toInt()),
        Light(0.92f, 0.56f, 0.14f, 0xFFFF7A1F.toInt()), Light(0.40f, 0.10f, 0.07f, 0xFFFFE2B0.toInt()),
    )

    /**
     * One Overnight photo inside [r]. lit: 0 = in shadow, 1 = flash-lit. day: 0 night → 1 daylight.
     * streak: bokeh lights smeared sideways (DRAG), 0..1. subject: draw the person.
     */
    private fun shot(c: Canvas, r: RectF, lit: Float, day: Float = 0f, dx: Float = 0f, streak: Float = 0f,
                     subject: Boolean = true, grainOn: Boolean = true) {
        c.save(); c.clipRect(r)
        val w = r.width(); val h = r.height()
        grad.shader = LinearGradient(0f, r.top, 0f, r.bottom,
            mix(0xFF17131F.toInt(), 0xFF8DB8E3.toInt(), day), mix(0xFF0A090D.toInt(), 0xFFE9D8C2.toInt(), day), Shader.TileMode.CLAMP)
        c.drawRect(r, grad)
        // bokeh (night lights), optionally streaked
        val night = 1f - day
        if (night > 0.02f) for (L in lights) {
            val cx = r.left + L.x * w; val cy = r.top + L.y * h; val rad = L.r * w
            if (streak > 0f) {
                line.shader = null
                line.strokeWidth = rad * 0.9f
                line.color = alpha(L.color, 0.38f * night)
                c.drawLine(cx - streak * w * 0.55f, cy, cx, cy, line)
            }
            grad.shader = RadialGradient(cx, cy, rad, intArrayOf(alpha(L.color, 0.75f * night), alpha(L.color, 0.28f * night), alpha(L.color, 0f)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, rad, grad)
        }
        if (subject) person(c, r, lit, day, dx, 1f)
        // direct flash: a hot center that falls off into the dark
        if (lit > 0f && night > 0.3f) {
            grad.shader = RadialGradient(r.centerX() + dx, r.top + h * 0.55f, w * 0.85f,
                intArrayOf(alpha(Color.WHITE, 0.16f * lit * night), alpha(Color.WHITE, 0f)), null, Shader.TileMode.CLAMP)
            c.drawRect(r, grad)
        }
        // vignette
        grad.shader = RadialGradient(r.centerX(), r.centerY(), hypot(w, h) * 0.62f,
            intArrayOf(0x00000000, 0x00000000, alpha(Color.BLACK, 0.55f * night + 0.15f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(r, grad)
        if (grainOn) c.drawRect(r, grain)
        c.restore()
    }

    /** Head-and-shoulders silhouette. Shadow when unlit; warm skin and a dark jacket when lit. */
    private fun person(c: Canvas, r: RectF, lit: Float, day: Float, dx: Float, a: Float) {
        val w = r.width(); val h = r.height()
        val cx = r.centerX() + dx
        val headCy = r.top + h * 0.53f
        val hrx = w * 0.15f; val hry = w * 0.19f
        val sy = headCy + w * 0.30f
        val L = clamp01(max(lit, day * 0.8f))
        // shoulders
        val sh = Path().apply {
            moveTo(cx - w * 0.56f, r.bottom + 2f)
            cubicTo(cx - w * 0.52f, sy + w * 0.10f, cx - w * 0.42f, sy, cx - w * 0.15f, sy - w * 0.03f)
            lineTo(cx + w * 0.15f, sy - w * 0.03f)
            cubicTo(cx + w * 0.42f, sy, cx + w * 0.52f, sy + w * 0.10f, cx + w * 0.56f, r.bottom + 2f)
            close()
        }
        grad.shader = LinearGradient(0f, sy, 0f, r.bottom, alpha(mix(0xFF0E0D12.toInt(), 0xFF3A3340.toInt(), L), a),
            alpha(mix(0xFF07070A.toInt(), 0xFF1F1A24.toInt(), L), a), Shader.TileMode.CLAMP)
        c.drawPath(sh, grad)
        // neck
        grad.shader = LinearGradient(0f, headCy, 0f, sy, alpha(mix(0xFF141216.toInt(), 0xFFC9845E.toInt(), L), a),
            alpha(mix(0xFF0F0E12.toInt(), 0xFF9A5E42.toInt(), L), a), Shader.TileMode.CLAMP)
        c.drawRect(cx - w * 0.06f, headCy + hry * 0.6f, cx + w * 0.06f, sy, grad)
        // head
        grad.shader = LinearGradient(0f, headCy - hry, 0f, headCy + hry, alpha(mix(0xFF161418.toInt(), 0xFFF7D3B5.toInt(), L), a),
            alpha(mix(0xFF101013.toInt(), 0xFFD8986F.toInt(), L), a), Shader.TileMode.CLAMP)
        c.drawOval(cx - hrx, headCy - hry, cx + hrx, headCy + hry, grad)
        // hair
        c.save()
        c.clipRect(cx - hrx * 1.3f, headCy - hry * 1.3f, cx + hrx * 1.3f, headCy - hry * 0.25f)
        fill.color = alpha(mix(0xFF0B0A0C.toInt(), 0xFF2B1D17.toInt(), L), a)
        c.drawOval(cx - hrx * 1.06f, headCy - hry * 1.08f, cx + hrx * 1.06f, headCy + hry * 0.6f, fill)
        c.restore()
        // rim light from the flash
        if (lit > 0.5f) {
            line.shader = null; line.color = alpha(Color.WHITE, 0.25f * (lit - 0.5f) * 2f * a); line.strokeWidth = 1.2f * d
            c.drawArc(cx - hrx, headCy - hry, cx + hrx, headCy + hry, 200f, 70f, false, line)
        }
    }

    /** A burst of light from the top of the frame, for the flash. */
    private fun flashBurst(c: Canvas, r: RectF, a: Float) {
        if (a <= 0f) return
        c.save(); c.clipRect(r)
        grad.shader = RadialGradient(r.centerX(), r.top - r.height() * 0.08f, r.height() * 1.25f,
            intArrayOf(alpha(Color.WHITE, 0.98f * a), alpha(0xFFFFF4E6.toInt(), 0.55f * a), alpha(Color.WHITE, 0f)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(r, grad)
        c.restore()
    }

    /** A print: cream border, soft shadow, optional tilt; [content] draws the photo inside. */
    private fun print(c: Canvas, r: RectF, rot: Float = 0f, a: Float = 1f, content: (RectF) -> Unit) {
        if (a <= 0f) return
        if (a < 1f) c.saveLayerAlpha(r.left - r.width(), r.top - r.height(), r.right + r.width(), r.bottom + r.height(), (a * 255).toInt())
        else c.save()
        c.rotate(rot, r.centerX(), r.centerY())
        fill.color = 0x55000000
        c.drawRoundRect(RectF(r.left + 1.5f * d, r.top + 3f * d, r.right + 1.5f * d, r.bottom + 4f * d), 3 * d, 3 * d, fill)
        fill.color = CREAM
        c.drawRoundRect(r, 2 * d, 2 * d, fill)
        val b = r.width() * 0.06f
        content(RectF(r.left + b, r.top + b, r.right - b, r.bottom - b * 2.6f))
        c.restore()
    }

    private fun corners(c: Canvas, r: RectF, color: Int = 0x55FFFFFF) {
        line.shader = null; line.color = color; line.strokeWidth = 1f * d
        val l = 9 * d; val i = 6 * d
        val a = RectF(r.left + i, r.top + i, r.right - i, r.bottom - i)
        c.drawLine(a.left, a.top, a.left + l, a.top, line); c.drawLine(a.left, a.top, a.left, a.top + l, line)
        c.drawLine(a.right, a.top, a.right - l, a.top, line); c.drawLine(a.right, a.top, a.right, a.top + l, line)
        c.drawLine(a.left, a.bottom, a.left + l, a.bottom, line); c.drawLine(a.left, a.bottom, a.left, a.bottom - l, line)
        c.drawLine(a.right, a.bottom, a.right - l, a.bottom, line); c.drawLine(a.right, a.bottom, a.right, a.bottom - l, line)
    }

    /** Four-point flash spark with a soft glow. */
    private fun spark(c: Canvas, x: Float, y: Float, size: Float, glow: Float) {
        if (glow > 0f) {
            grad.shader = RadialGradient(x, y, size * 3.2f, intArrayOf(alpha(0xFFFFD8A8.toInt(), 0.7f * glow), 0x00FF7A1F), null, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, size * 3.2f, grad)
        }
        fill.color = mix(ORANGE, CREAM, glow)
        val p = Path().apply {
            moveTo(x, y - size); lineTo(x + size * 0.2f, y - size * 0.2f); lineTo(x + size, y)
            lineTo(x + size * 0.2f, y + size * 0.2f); lineTo(x, y + size); lineTo(x - size * 0.2f, y + size * 0.2f)
            lineTo(x - size, y); lineTo(x - size * 0.2f, y - size * 0.2f); close()
        }
        c.drawPath(p, fill)
    }

    private fun ripple(c: Canvas, x: Float, y: Float, f: Float) {
        line.shader = null
        line.color = alpha(Color.WHITE, 0.9f * (1f - f)); line.strokeWidth = 1.6f * d
        c.drawCircle(x, y, 8 * d + f * 26 * d, line)
        fill.color = alpha(Color.WHITE, 0.35f * (1f - f))
        c.drawCircle(x, y, 10 * d, fill)
    }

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

    /** Orange LED date-stamp text, like the album headers. */
    private fun ledText(c: Canvas, s: String, x: Float, y: Float, sp: Float, a: Float = 1f, align: Paint.Align = Paint.Align.CENTER) {
        if (a <= 0f) return
        led.textSize = sp * d; led.textAlign = align
        led.color = alpha(0xFFFF7A3A.toInt(), a)
        led.setShadowLayer(sp * d * 0.45f, 0f, 0f, alpha(0xFFFF5A1A.toInt(), 0.6f * a))
        c.drawText(Albums.ledText(s), x, y, led)
    }

    // ---------- phone mockup (the real camera screen, simplified) ----------

    private class Phone(val body: RectF, val finder: RectF, val thumb: RectF, val roll: RectF, val mode: RectF)

    private fun phone(c: Canvas, modeText: String = "NIGHT"): Phone {
        val ph = height * 0.96f
        val pw = min(ph * 0.48f, width * 0.62f)
        val h = pw / 0.48f
        val body = RectF(width / 2f - pw / 2, height / 2f - h / 2, width / 2f + pw / 2, height / 2f + h / 2)
        fill.color = 0xFF050505.toInt(); c.drawRoundRect(body, pw * 0.12f, pw * 0.12f, fill)
        line.shader = null; line.color = 0xFF2C2C2C.toInt(); line.strokeWidth = 1.4f * d
        c.drawRoundRect(body, pw * 0.12f, pw * 0.12f, line)
        val inset = pw * 0.06f
        val fw = pw - inset * 2
        val finder = RectF(body.left + inset, body.top + h * 0.13f, body.right - inset, body.top + h * 0.13f + fw * 1.5f)
        // top bar
        label(c, "AF", body.left + inset + 2 * d, body.top + h * 0.085f, 8f, Ui.DIM, Paint.Align.LEFT)
        label(c, modeText, body.right - inset, body.top + h * 0.085f, 9f, if (modeText == "NIGHT") ORANGE else Color.WHITE, Paint.Align.RIGHT)
        val mode = RectF(body.right - inset - 30 * d, body.top + h * 0.06f, body.right - inset, body.top + h * 0.1f)
        line.color = if (modeText == "NIGHT") ORANGE else Color.WHITE; line.strokeWidth = 1.5f * d
        c.drawLine(body.right - inset - 14 * d, body.top + h * 0.1f, body.right - inset - 2 * d, body.top + h * 0.1f, line)
        // bottom: roll thumbnail + load-roll ring
        val s = pw * 0.17f
        val by = finder.bottom + (body.bottom - finder.bottom) * 0.5f
        val thumb = RectF(body.left + inset * 1.6f, by - s / 2, body.left + inset * 1.6f + s, by + s / 2)
        val roll = RectF(body.right - inset * 1.6f - s, by - s / 2, body.right - inset * 1.6f, by + s / 2)
        fill.color = 0xFF1A1A1A.toInt(); c.drawRoundRect(thumb, s * 0.28f, s * 0.28f, fill)
        line.color = 0x88FFFFFF.toInt(); line.strokeWidth = 1.2f * d
        c.drawRoundRect(roll, s * 0.3f, s * 0.3f, line)
        return Phone(body, finder, thumb, roll, mode)
    }

    // ---------- scenes ----------

    /** In the phone: tap → instant flash → the photo drops into the thumbnail. */
    private fun drawTap(c: Canvas, t: Long) {
        val p = phone(c)
        val fire = 900L
        shot(c, p.finder, if (t >= fire) 1f else 0f)
        corners(c, p.finder)
        if (t in 450..900) ripple(c, p.finder.centerX(), p.finder.centerY() + p.finder.height() * 0.12f, ramp(t, 450, 900))
        flashBurst(c, p.finder, flashA(t - fire))
        if (t in fire..1700) label(c, "0 ms", p.finder.centerX(), p.finder.top + 22 * d, 11f, alpha(ORANGE, 1f - ramp(t, 1400, 1700)))
        // the photo lifts out of the viewfinder and shrinks into the thumbnail
        val go = easeInOut(ramp(t, 1500, 2300))
        if (t in 1500..2300) {
            val r = RectF(lerp(p.finder.left, p.thumb.left, go), lerp(p.finder.top, p.thumb.top, go),
                lerp(p.finder.right, p.thumb.right, go), lerp(p.finder.bottom, p.thumb.bottom, go))
            print(c, r, rot = sin(go * PI.toFloat()) * -8f) { shot(c, it, 1f, grainOn = false) }
        }
        if (t > 2300) {
            val a = 1f - ramp(t, 3100, 3400)
            c.save()
            val path = Path().apply { addRoundRect(p.thumb, p.thumb.width() * 0.28f, p.thumb.width() * 0.28f, Path.Direction.CW) }
            c.clipPath(path)
            shot(c, p.thumb, a, grainOn = false)
            if (a < 1f) { fill.color = alpha(0xFF1A1A1A.toInt(), 1f - a); c.drawRect(p.thumb, fill) }
            c.restore()
        }
    }

    /** In the phone: hold and slide; the ruler moves, the EV box reads out, the shot brightens or darkens. */
    private fun drawExposure(c: Canvas, t: Long) {
        val p = phone(c)
        val ev = sin((t.toFloat() / scene.loopMs) * 2f * PI.toFloat()) * 2f
        shot(c, p.finder, 1f)
        c.save(); c.clipRect(p.finder)
        fill.color = if (ev > 0) alpha(0xFFFFF4E6.toInt(), ev * 0.14f) else alpha(Color.BLACK, -ev * 0.26f)
        c.drawRect(p.finder, fill)
        // ruler on the left
        val x = p.finder.left + 12 * d
        for (i in -8..8) {
            val y = p.finder.centerY() + (i * 0.5f - ev) * p.finder.height() * 0.08f
            if (y < p.finder.top + 8 * d || y > p.finder.bottom - 8 * d) continue
            line.shader = null; line.color = if (i == 0) ORANGE else 0x88FFFFFF.toInt(); line.strokeWidth = 1f * d
            c.drawLine(x, y, x + if (i % 2 == 0) 10 * d else 6 * d, y, line)
        }
        line.color = ORANGE; line.strokeWidth = 1.8f * d
        c.drawLine(x - 3 * d, p.finder.centerY(), x + 16 * d, p.finder.centerY(), line)
        c.restore()
        corners(c, p.finder)
        // EV box, like the app's
        val bw = p.finder.width() * 0.5f; val bh = 40 * d
        val box = RectF(p.finder.centerX() - bw / 2, p.finder.centerY() - bh / 2, p.finder.centerX() + bw / 2, p.finder.centerY() + bh / 2)
        fill.color = 0xCC1E1E1E.toInt(); c.drawRoundRect(box, 8 * d, 8 * d, fill)
        label(c, "NIGHT EXP", box.centerX(), box.top + 13 * d, 6.5f, Ui.DIM)
        ledText(c, (if (ev >= 0) "+" else "-") + "%.1f EV".format(abs(ev)), box.centerX(), box.bottom - 9 * d, 12f)
        // finger
        val fy = p.finder.centerY() - ev * p.finder.height() * 0.14f
        grad.shader = RadialGradient(p.finder.right - 26 * d, fy, 16 * d, intArrayOf(0x66FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawCircle(p.finder.right - 26 * d, fy, 16 * d, grad)
    }

    /**
     * SINGLE / BURST / DOUBLE. Burst is one press that fires five flashes on its own (one line);
     * double is two separate presses (two lines, each with its own tap).
     */
    private fun drawModes(c: Canvas, t: Long) {
        val rows = listOf(Ui.Icon.SINGLE to "SINGLE", Ui.Icon.BURST to "BURST ×5", Ui.Icon.DOUBLE to "DOUBLE")
        // each row: segments of timeline (start, end) and flashes within them; a tap starts every segment
        val segs = listOf(
            listOf(0.0f to 0.42f),
            listOf(0.0f to 1.0f),
            listOf(0.0f to 0.42f, 0.58f to 1.0f),
        )
        val flashes = listOf(listOf(0.10f), listOf(0.10f, 0.26f, 0.42f, 0.58f, 0.74f), listOf(0.10f, 0.68f))
        val play = ramp(t, 250, 2900)
        val rowH = height / 3f
        val x0 = 54 * d; val x1 = width * 0.44f
        val fw = min(rowH * 0.58f, (width - (x1 + 22 * d) - 10 * d) / 1.96f)
        val fh = fw * 1.42f
        val rx = x1 + 22 * d
        for ((i, row) in rows.withIndex()) {
            val cy = rowH * i + rowH / 2f
            icon(c, row.first, 22 * d, cy - 9 * d, 28 * d, ORANGE)
            label(c, row.second, 22 * d, cy + 17 * d, 8f, Ui.DIM)
            fun xAt(f: Float) = lerp(x0, x1, f)
            for ((s0, s1) in segs[i]) {
                line.shader = null; line.color = 0x22FFFFFF; line.strokeWidth = 2f * d
                c.drawLine(xAt(s0), cy, xAt(s1), cy, line)
                val pf = play.coerceIn(s0, s1)
                if (play > s0) {
                    line.shader = LinearGradient(xAt(s0), 0f, xAt(pf) + 1f, 0f, 0x00FF7A1F, 0x99FF7A1F.toInt(), Shader.TileMode.CLAMP)
                    c.drawLine(xAt(s0), cy, max(xAt(s0) + 1f, xAt(pf)), cy, line); line.shader = null
                }
                // the press that starts this segment
                val tapSince = ((play - s0) * 2650).toLong() + 120
                if (tapSince in 0..520) ripple(c, xAt(s0) + 2 * d, cy - 17 * d, tapSince / 520f)
            }
            var fired = 0
            val sinceList = ArrayList<Long>()
            for (f in flashes[i]) {
                val fx = xAt(f)
                val since = ((play - f) * 2650).toLong()
                if (play >= f) { fired++; sinceList.add(since) }
                val glow = if (since in 0..380) 1f - since / 380f else 0f
                if (play >= f) spark(c, fx, cy, (3.5f + 3.5f * glow) * d, glow)
                else { fill.color = 0x33FFFFFF; c.drawCircle(fx, cy, 2 * d, fill) }
            }
            val top = cy - fh / 2
            when (i) {
                0 -> if (fired > 0) {
                    val s = back(ramp(sinceList[0], 0, 320))
                    val r = RectF(rx, top, rx + fw, top + fh)
                    scaled(c, r, s) { print(c, it, -3f) { pr -> shot(c, pr, 1f, grainOn = false) } }
                }
                1 -> for (k in 0 until fired) {
                    val s = back(ramp(sinceList[k], 0, 260))
                    val o = k * fw * 0.24f
                    val r = RectF(rx + o, top, rx + o + fw, top + fh)
                    scaled(c, r, s) { print(c, it, -8f + k * 4f) { pr -> shot(c, pr, 1f, dx = (k - 2) * 1.5f * d, grainOn = false) } }
                }
                2 -> if (fired >= 1) {
                    val r = RectF(rx, top, rx + fw, top + fh)
                    val merge = if (fired >= 2) easeOut(ramp(sinceList[1], 0, 700)) else 0f
                    print(c, r, -3f) { pr ->
                        shot(c, pr, 1f, dx = if (fired >= 2) -pr.width() * 0.14f else 0f, grainOn = false)
                        if (fired >= 2) {   // the second exposure layered on top, see-through
                            c.saveLayerAlpha(pr.left, pr.top, pr.right, pr.bottom, (150 * merge).toInt())
                            c.clipRect(pr)
                            person(c, pr, 1f, 0f, lerp(pr.width() * 0.6f, pr.width() * 0.14f, merge), 1f)
                            c.restore()
                        }
                    }
                }
            }
        }
    }

    private fun scaled(c: Canvas, r: RectF, s: Float, draw: (RectF) -> Unit) {
        if (s <= 0f) return
        c.save(); c.scale(s, s, r.centerX(), r.centerY()); draw(r); c.restore()
    }

    /** BLUR: instant flash, smear added after (center stays sharp). DRAG: 1/5 s of real light trails, then the flash. */
    private fun drawEffects(c: Canvas, t: Long) {
        val gap = 16 * d
        val fw = min((width - gap * 3) / 2f, (height - 120 * d) / 1.5f)
        val fh = fw * 1.5f
        val top = (height - fh) / 2f - 10 * d
        val left = RectF(width / 2f - gap / 2 - fw, top, width / 2f - gap / 2, top + fh)
        val right = RectF(width / 2f + gap / 2, top, width / 2f + gap / 2 + fw, top + fh)
        icon(c, Ui.Icon.BLUR, left.left + 10 * d, top - 18 * d, 20 * d, ORANGE)
        label(c, "BLUR", left.left + 26 * d, top - 14 * d, 9.5f, Ui.SOFT, Paint.Align.LEFT)
        icon(c, Ui.Icon.DRAG, right.left + 10 * d, top - 18 * d, 20 * d, ORANGE)
        label(c, "DRAG", right.left + 26 * d, top - 14 * d, 9.5f, Ui.SOFT, Paint.Align.LEFT)

        // --- BLUR --- smear that grows smoothly toward the edges; the middle stays sharp
        val bFire = 500L
        val smear = easeOut(ramp(t, 850, 1750))
        val bLit = if (t >= bFire) 1f else 0f
        if (smear <= 0f) shot(c, left, bLit)
        else {
            val bmp = cachedShot(left.width().toInt(), left.height().toInt(), bLit)
            val strips = 24
            val sw = left.width() / strips
            for (j in 0 until strips) {
                val sx0 = left.left + j * sw
                val mid = (j + 0.5f) / strips * 2f - 1f            // -1 (left edge) .. 1 (right edge)
                val edge = clamp01((abs(mid) - 0.12f) / 0.88f).let { it * it }
                val dir = if (mid < 0) -1f else 1f
                c.save(); c.clipRect(sx0, left.top, sx0 + sw + 1f, left.bottom)
                bmpPaint.alpha = 255
                c.drawBitmap(bmp, left.left, left.top, bmpPaint)
                for (k in 1..6) {
                    bmpPaint.alpha = (52 * smear * edge).toInt()
                    if (bmpPaint.alpha < 2) break
                    c.drawBitmap(bmp, left.left + dir * k * smear * edge * left.width() * 0.035f, left.top, bmpPaint)
                }
                c.restore()
            }
            c.save(); c.clipRect(left); c.drawRect(left, grain); c.restore()
        }
        flashBurst(c, left, flashA(t - bFire))
        corners(c, left)

        // --- DRAG ---
        val open = ramp(t, 400, 2500)
        val dFire = 2500L
        val walk = right.width() * 0.11f
        if (t < dFire) {
            shot(c, right, 0f, streak = easeOut(open) * 0.9f, subject = false)
            if (open > 0f) {
                c.save(); c.clipRect(right)
                person(c, right, 0.12f, 0f, lerp(-walk, walk, open), 0.7f)
                c.restore()
            }
        } else {
            shot(c, right, 1f, streak = 0.9f, subject = false)
            c.save(); c.clipRect(right)
            for (k in 0..4) person(c, right, 0.2f, 0f, lerp(-walk, walk, k / 4f), 0.14f)
            person(c, right, 1f, 0f, walk, 1f)
            c.restore()
        }
        flashBurst(c, right, flashA(t - dFire))
        corners(c, right)

        // timelines
        val by = left.bottom + 16 * d
        line.shader = null; line.strokeWidth = 2.5f * d
        line.color = 0x22FFFFFF; c.drawLine(left.left, by, left.right, by, line)
        if (t >= bFire) spark(c, left.left + 5 * d, by, 4 * d, flashA(t - bFire))
        label(c, "INSTANT", left.centerX(), by + 18 * d, 8f, Ui.DIM)
        line.color = 0x22FFFFFF; c.drawLine(right.left, by, right.right, by, line)
        line.color = ORANGE; c.drawLine(right.left, by, lerp(right.left, right.right, open), by, line)
        if (t >= dFire) spark(c, right.right, by, 4 * d, flashA(t - dFire))
        label(c, "1/5 sec", right.centerX(), by + 18 * d, 8f, Ui.DIM)
    }

    /** One frame drifting from night (flash pops) to day (no flash). */
    private fun drawNightDay(c: Canvas, t: Long) {
        val ph = (t.toFloat() / scene.loopMs)
        val day = clamp01((sin(ph * 2f * PI.toFloat() - PI.toFloat() / 2f) + 1f) / 2f * 1.4f - 0.2f)
        val isNight = day < 0.5f
        val fw = min(width * 0.56f, height * 0.78f / 1.5f); val fh = fw * 1.5f
        val r = RectF(width / 2f - fw / 2, height / 2f - fh / 2 + 10 * d, width / 2f + fw / 2, height / 2f + fh / 2 + 10 * d)
        val since = (t % 1150) - 250
        val pop = if (isNight) flashA(since) else 0f
        shot(c, r, if (isNight && since >= 0) 1f else 0f, day = day)
        flashBurst(c, r, pop)
        corners(c, r)
        // mode label like the app, plus a small light meter
        label(c, if (isNight) "NIGHT" else "DAY", r.right, r.top - 16 * d, 12f, if (isNight) ORANGE else Color.WHITE, Paint.Align.RIGHT)
        line.shader = null; line.color = if (isNight) ORANGE else Color.WHITE; line.strokeWidth = 1.8f * d
        c.drawLine(r.right - 18 * d, r.top - 9 * d, r.right - 2 * d, r.top - 9 * d, line)
        val mx0 = r.left; val mx1 = r.left + r.width() * 0.45f; val my = r.top - 20 * d
        line.color = 0x22FFFFFF; line.strokeWidth = 2.5f * d; c.drawLine(mx0, my, mx1, my, line)
        line.color = mix(ORANGE, Color.WHITE, day); c.drawLine(mx0, my, lerp(mx0, mx1, 0.08f + day * 0.92f), my, line)
        if (isNight) spark(c, mx1 + 12 * d, my, 4 * d, pop)
    }

    /** Shots land face down (hidden), the night passes, and at 8 AM they flip over. */
    private fun drawRolls(c: Canvas, t: Long) {
        val cols = 3; val rowsN = 2; val n = cols * rowsN
        val gap = 12 * d
        val cw = min((width - gap * (cols + 1)) / cols, (height * 0.62f - gap) / rowsN / 1.45f)
        val ch = cw * 1.45f
        val gw = cols * cw + (cols - 1) * gap
        val gx = (width - gw) / 2f; val gy = height * 0.13f
        val every = 340L
        val taken = ((t - 200) / every + 1).toInt().coerceIn(0, n)
        ledText(c, "%02d/36".format(if (t < 200) 0 else taken), width / 2f, gy - 12 * d, 12f)
        val flipStart = 4100L
        for (i in 0 until n) {
            val col = i % cols; val row = i / cols
            val r = RectF(gx + col * (cw + gap), gy + row * (ch + gap), gx + col * (cw + gap) + cw, gy + row * (ch + gap) + ch)
            if (i >= taken) {
                line.shader = null; line.color = 0x1FFFFFFF; line.strokeWidth = 1f * d
                c.drawRoundRect(r, 3 * d, 3 * d, line); continue
            }
            val landed = 200 + i * every
            val drop = easeOut(ramp(t, landed, landed + 260))
            val fl = ramp(t, flipStart + i * 170L, flipStart + i * 170L + 360)
            val sx = abs(cos(fl * PI.toFloat()))
            c.save()
            c.translate(0f, (1f - drop) * -14 * d)
            c.scale(max(sx, 0.02f), 1f, r.centerX(), r.centerY())
            if (fl < 0.5f) {
                // face down: hidden
                fill.color = alpha(0x55000000, drop)
                c.drawRoundRect(RectF(r.left + 1.5f * d, r.top + 3 * d, r.right + 1.5f * d, r.bottom + 3 * d), 3 * d, 3 * d, fill)
                fill.color = alpha(0xFF19181B.toInt(), drop); c.drawRoundRect(r, 3 * d, 3 * d, fill)
                line.shader = null; line.color = alpha(0xFF2E2C31.toInt(), drop); line.strokeWidth = 1f * d
                c.drawRoundRect(r, 3 * d, 3 * d, line)
                // film edge marks
                line.color = alpha(0xFF2E2C31.toInt(), drop); line.strokeWidth = 2f * d
                var x = r.left + 6 * d
                while (x < r.right - 6 * d) { c.drawLine(x, r.top + 6 * d, x + 3 * d, r.top + 6 * d, line); c.drawLine(x, r.bottom - 6 * d, x + 3 * d, r.bottom - 6 * d, line); x += 8 * d }
                icon(c, Ui.Icon.EYE_OFF, r.centerX(), r.centerY(), cw * 0.42f, alpha(0x80FFFFFF.toInt(), drop))
            } else {
                print(c, r) { shot(c, it, 1f, dx = (i % 3 - 1) * 2 * d, grainOn = false) }
            }
            c.restore()
            val fa = flashA(t - landed + 60)
            if (fa > 0f) spark(c, r.centerX(), r.top - 4 * d, 4 * d, fa)
        }
        // overnight: the moon sets, the sun comes up at 8:00 AM
        val by = gy + rowsN * ch + gap + 40 * d
        val moonA = ramp(t, 2400, 2700) * (1f - ramp(t, 3300, 3600))
        val sunA = ramp(t, 3500, 3900) * (1f - ramp(t, 6200, 6600))
        if (moonA > 0f) {
            val mx = width / 2f - 44 * d; val my = by - 6 * d + (1f - moonA) * 8 * d
            fill.color = alpha(0xFFDCE3EE.toInt(), moonA); c.drawCircle(mx, my, 9 * d, fill)
            fill.color = Color.BLACK; c.drawCircle(mx + 4 * d, my - 3 * d, 8 * d, fill)
            ledText(c, "OVERNIGHT", width / 2f + 10 * d, by, 11f, moonA)
        }
        if (sunA > 0f) {
            val sx = width / 2f - 52 * d; val sy = by - 6 * d + (1f - sunA) * 10 * d
            fill.color = alpha(ORANGE, sunA); c.drawCircle(sx, sy, 7 * d, fill)
            line.shader = null; line.color = alpha(ORANGE, sunA); line.strokeWidth = 1.4f * d
            for (k in 0 until 8) {
                val a = k * PI / 4
                c.drawLine(sx + cos(a).toFloat() * 10 * d, sy + sin(a).toFloat() * 10 * d, sx + cos(a).toFloat() * 13 * d, sy + sin(a).toFloat() * 13 * d, line)
            }
            ledText(c, "8:00 AM", width / 2f + 10 * d, by, 12f, sunA)
        }
    }
}
