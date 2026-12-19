package app.flashcam

import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import kotlin.math.max
import kotlin.math.min

/**
 * ImageView with pinch-to-zoom, drag to pan, and double-tap to zoom in/out.
 * When not zoomed, horizontal flings are passed to [onSwipe] so the viewer can change photos.
 */
class ZoomImageView(ctx: Context) : ImageView(ctx) {

    var onSwipe: ((dir: Int) -> Unit)? = null   // -1 = swipe left, +1 = swipe right
    /** Hold then slide: phase 0 = start, 1 = moving (dy px, up = positive), 2 = released. */
    var onHoldDrag: ((phase: Int, dy: Float) -> Unit)? = null
    var onTap: (() -> Unit)? = null   // single tap (after double-tap is ruled out)
    /**
     * One-finger vertical drag when not zoomed: phase 0 = start, 1 = moving, 2 = released.
     * dy = px from where the finger went down (down = positive); vy = release speed in px/s.
     */
    var onVerticalDrag: ((phase: Int, dy: Float, vy: Float) -> Unit)? = null
    private var vDrag = false
    private var vDownRawX = 0f
    private var vDownRawY = 0f
    private var vTracker: android.view.VelocityTracker? = null
    private var holding = false
    private var holdDownX = 0f
    private var holdDownY = 0f
    private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
    private val holdStart = Runnable {
        holding = true
        parent?.requestDisallowInterceptTouchEvent(true)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onHoldDrag?.invoke(0, 0f)
    }

    private val m = Matrix()
    private var baseScale = 1f
    private var zoom = 1f
    private val maxZoom = 6f
    private val density = resources.displayMetrics.density

    init {
        scaleType = ScaleType.MATRIX
    }

    val isZoomed get() = zoom > 1.02f

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val target = (zoom * d.scaleFactor).coerceIn(1f, maxZoom)
            val f = target / zoom
            zoom = target
            m.postScale(f, f, d.focusX, d.focusY)
            clampAndApply()
            return true
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!isZoomed) return false
            m.postTranslate(-dx, -dy)
            clampAndApply()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onTap?.invoke(); return onTap != null
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (isZoomed) {
                reset()
            } else {
                zoom = 2.5f
                m.postScale(2.5f, 2.5f, e.x, e.y)
                clampAndApply()
            }
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (isZoomed) return false
            val s = e1 ?: return false
            val dx = e2.x - s.x
            if (kotlin.math.abs(dx) > 60 * density && kotlin.math.abs(dx) > kotlin.math.abs(e2.y - s.y)) {
                onSwipe?.invoke(if (dx < 0) -1 else 1)
                return true
            }
            return false
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (handleVertical(event)) return true
        if (onHoldDrag != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    holdDownX = event.x; holdDownY = event.y; holding = false
                    if (!isZoomed) postDelayed(holdStart, 300)
                }
                MotionEvent.ACTION_POINTER_DOWN -> removeCallbacks(holdStart)
                MotionEvent.ACTION_MOVE -> {
                    if (holding) { onHoldDrag?.invoke(1, holdDownY - event.y); return true }
                    if (kotlin.math.abs(event.x - holdDownX) > slop * 2 || kotlin.math.abs(event.y - holdDownY) > slop * 2) removeCallbacks(holdStart)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(holdStart)
                    if (holding) { holding = false; parent?.requestDisallowInterceptTouchEvent(false); onHoldDrag?.invoke(2, 0f); return true }
                }
            }
            if (holding) return true
        }
        scaleDetector.onTouchEvent(event)
        if (!scaleDetector.isInProgress) gestures.onTouchEvent(event)
        if (isZoomed || event.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    /** Claims a mostly-vertical one-finger drag (swipe up for info, down to close). */
    private fun handleVertical(e: MotionEvent): Boolean {
        val cb = onVerticalDrag ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                vDrag = false
                vTracker?.recycle(); vTracker = android.view.VelocityTracker.obtain().also { track(it, e) }
                vDownRawX = e.rawX; vDownRawY = e.rawY
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (vDrag) { vDrag = false; cb(2, 0f, 0f) }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                vTracker?.let { track(it, e) }
                // screen coordinates: the photo itself moves while dragging, so its own would feed back
                val dx = e.rawX - vDownRawX; val dy = e.rawY - vDownRawY
                if (!vDrag && !holding && !isZoomed && e.pointerCount == 1 &&
                    kotlin.math.abs(dy) > slop * 1.5f && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.3f) {
                    vDrag = true
                    removeCallbacks(holdStart)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    cb(0, dy, 0f)
                }
                if (vDrag) { cb(1, dy, 0f); return true }
                return false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!vDrag) return false
                vTracker?.let { track(it, e) }
                vTracker?.computeCurrentVelocity(1000)
                val vy = if (e.actionMasked == MotionEvent.ACTION_CANCEL) 0f else (vTracker?.yVelocity ?: 0f)
                vDrag = false
                parent?.requestDisallowInterceptTouchEvent(false)
                cb(2, e.rawY - vDownRawY, vy)
                return true
            }
        }
        return vDrag
    }

    private fun track(t: android.view.VelocityTracker, e: MotionEvent) {
        val c = MotionEvent.obtain(e); c.setLocation(e.rawX, e.rawY); t.addMovement(c); c.recycle()
    }

    override fun setImageBitmap(bm: android.graphics.Bitmap?) {
        super.setImageBitmap(bm)
        post { reset() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        reset()
    }

    /** Fit the whole photo on screen, centered. */
    fun reset() {
        val d = drawable ?: return
        val vw = width.toFloat(); val vh = height.toFloat()
        if (vw <= 0 || vh <= 0) return
        val dw = d.intrinsicWidth.toFloat(); val dh = d.intrinsicHeight.toFloat()
        baseScale = min(vw / dw, vh / dh)
        zoom = 1f
        m.reset()
        m.postScale(baseScale, baseScale)
        m.postTranslate((vw - dw * baseScale) / 2f, (vh - dh * baseScale) / 2f)
        imageMatrix = m
    }

    /** Keep the photo from being dragged off-screen; center it on any axis smaller than the view. */
    private fun clampAndApply() {
        val d = drawable ?: return
        val r = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        m.mapRect(r)
        val vw = width.toFloat(); val vh = height.toFloat()
        val dx = when {
            r.width() <= vw -> vw / 2f - r.centerX()
            r.left > 0 -> -r.left
            r.right < vw -> vw - r.right
            else -> 0f
        }
        val dy = when {
            r.height() <= vh -> vh / 2f - r.centerY()
            r.top > 0 -> -r.top
            r.bottom < vh -> vh - r.bottom
            else -> 0f
        }
        m.postTranslate(dx, dy)
        imageMatrix = m
    }
}
