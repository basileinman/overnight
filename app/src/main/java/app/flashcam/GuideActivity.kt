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

