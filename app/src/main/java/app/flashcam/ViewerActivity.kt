package app.flashcam

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import java.util.concurrent.Executors

/** Full-screen viewer: fluid swipe between frames, pinch-zoom, share / ♥ / delete / edit, burst loop. */
class ViewerActivity : ComponentActivity() {
    companion object {
        /** Show only these photos (an album), in this order. */
        const val EXTRA_NAMES = "names"
    }


    private val ORANGE = GalleryActivity.ORANGE
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newFixedThreadPool(2)
    private var photos: List<Roll.Photo> = emptyList()
    private var favOnly = false

    private lateinit var pager: ViewPager2
    private lateinit var numText: TextView
    private lateinit var heart: ImageView
    private lateinit var heartIcon: Ui.IconDrawable
    private lateinit var loopBtn: TextView
    private lateinit var infoBtn: TextView
    private lateinit var infoPanel: LinearLayout
    private var showInfo = false
    private val adapter = PageAdapter()
    private lateinit var evRuler: EvRuler
    private lateinit var evBox: TextView
    private var holdEv = 0f

    private val LOOP_MS = 130
    private lateinit var gifBtn: TextView
    private var looping = false
    private var loopFrames: List<Bitmap> = emptyList()
    private var loopIdx = 0
    private val loopTick = object : Runnable {
        override fun run() {
            if (!looping || loopFrames.isEmpty()) return
            val f = loopFrames[loopIdx % loopFrames.size]
            // first frame refits the view; after that swap pixels only, so zoom and position hold
            if (loopIdx == 0) currentImage()?.setImageBitmap(f)
            else currentImage()?.setImageDrawable(android.graphics.drawable.BitmapDrawable(resources, f))
            loopIdx++
            main.postDelayed(this, LOOP_MS.toLong())
        }
    }

    private val deletePrompt = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { reload() }

    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        favOnly = intent.getBooleanExtra(GalleryActivity.EXTRA_FAV_ONLY, false)
        val startIndex = intent.getIntExtra(GalleryActivity.EXTRA_INDEX, 0)

        // keep portrait (not on Android 8.0, where a see-through screen can't lock orientation)
        if (android.os.Build.VERSION.SDK_INT != 26) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // the black backdrop covers the whole screen, under the status and navigation bars too;
        // only the content inside (root) is padded away from the bars
        val outer = FrameLayout(this)
        backdrop = View(this).apply { setBackgroundColor(Color.BLACK) }
        outer.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        val root = FrameLayout(this)
        outer.addView(root, FrameLayout.LayoutParams(-1, -1))
        pager = ViewPager2(this).apply {
            adapter = this@ViewerActivity.adapter
            offscreenPageLimit = 1
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) { stopLoop(); updateBars() }
            })
        }
        root.addView(pager, FrameLayout.LayoutParams(-1, -1))
        evRuler = EvRuler(this).apply { range = 3f; visibility = View.GONE }  // left side, same as the camera
        root.addView(evRuler, FrameLayout.LayoutParams(dp(56), -1, Gravity.START).apply { topMargin = dp(90); bottomMargin = dp(140) })
        evBox = label("", ORANGE).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xCC1E1E1E.toInt()); cornerRadius = dp(10).toFloat() }
            visibility = View.GONE
        }
        root.addView(evBox, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // top: CLOSE   001   EDIT
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)   // the buttons carry the padding, so their tap areas are big
        }
        val close = label("CLOSE", ORANGE).apply { pad(16, 16, 16, 16); setOnClickListener { finish() } }
        numText = label("", 0x99FFFFFF.toInt()).apply { gravity = Gravity.CENTER }
        showInfo = getSharedPreferences("flashcam", MODE_PRIVATE).getBoolean("showInfo", false)
        infoBtn = label("INFO", Color.WHITE).apply {
            pad(16, 16, 11, 16)
            setOnClickListener { if (showInfo) closeInfo() else openInfo() }
        }
        val edit = label("EDIT", Color.WHITE).apply {
            pad(11, 16, 16, 16)
            setOnClickListener {
                val p = current() ?: return@setOnClickListener
                stopLoop()
                startActivity(Intent(this@ViewerActivity, EditActivity::class.java).putExtra("uri", p.uri.toString()))
            }
        }
        top.addView(close, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(numText, LinearLayout.LayoutParams(0, -2, 1f))
        val right = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        right.addView(infoBtn); right.addView(edit)
        top.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        topBar = top

        // bottom: SHARE   ♥   DELETE   (+ LOOP for bursts)
        val bottomCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        loopBtn = label("▶ PLAY", Color.WHITE).apply {
            pad(18, 12, 18, 12)
            setOnClickListener { if (looping) stopLoop() else startLoop() }
        }
        gifBtn = label("SAVE GIF", Ui.DIM).apply {
            pad(18, 12, 18, 12)
            setOnClickListener { exportGif() }
        }
        val burstRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            visibility = View.GONE
            addView(loopBtn); addView(gifBtn)
        }
        burstControls = burstRow
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        val share = label("SHARE", Color.WHITE).apply {
            pad(16, 18, 16, 18)
            setOnClickListener { current()?.let { RollActions.share(this@ViewerActivity, listOf(it.uri)) } }
        }
        heartIcon = Ui.IconDrawable(this, Ui.Icon.HEART, Color.WHITE)
        heart = ImageView(this).apply {
            setImageDrawable(heartIcon)
            pad(0, 18, 0, 18)
            contentDescription = "Favorite"
            setOnClickListener {
                val p = current() ?: return@setOnClickListener
                Roll.setFavorite(this@ViewerActivity, p.id, !Roll.isFavorite(this@ViewerActivity, p.id))
                updateBars()
            }
        }
        val del = label("DELETE", Color.WHITE).apply {
            gravity = Gravity.END
            pad(16, 18, 16, 18)
            setOnClickListener {
                val p = current() ?: return@setOnClickListener
                stopLoop()
                if (RollActions.delete(this@ViewerActivity, listOf(p.uri), deletePrompt)) reload()
            }
        }
        bottom.addView(share, LinearLayout.LayoutParams(0, -2, 1f))
        bottom.addView(heart, LinearLayout.LayoutParams(0, dp(62), 1f))
        bottom.addView(del, LinearLayout.LayoutParams(0, -2, 1f))
        infoPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(16), dp(22), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xD90A0A0A.toInt()); cornerRadius = dp(14).toFloat() }
            visibility = View.GONE
        }
        bottomCol.addView(infoPanel, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14), 0, dp(14), dp(8)) })
        bottomCol.addView(burstRow)
        bottomCol.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        root.addView(bottomCol, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        bottomBar = bottomCol

        setContentView(outer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        loadList { pager.setCurrentItem(startIndex.coerceIn(0, (photos.size - 1).coerceAtLeast(0)), false); updateBars() }
    }

    override fun onResume() {
        super.onResume()
        if (photos.isNotEmpty()) reload()  // picks up edits
    }

    override fun onPause() {
        super.onPause()
        stopLoop()
    }

    override fun onDestroy() {
        super.onDestroy()
        loader.shutdownNow()
    }

    private fun loadList(then: () -> Unit) {
        loader.execute {
            var list = Roll.load(this)
            if (favOnly) { val f = Roll.favorites(this); list = list.filter { it.id in f } }
            intent.getStringArrayListExtra(EXTRA_NAMES)?.let { names ->
                val byName = list.associateBy { it.name }
                list = names.mapNotNull { byName[it] }
            }
            main.post {
                photos = list
                adapter.notifyDataSetChanged()
                if (photos.isEmpty()) finish() else then()
            }
        }
    }

    private fun reload() {
        val keep = pager.currentItem
        loadList { pager.setCurrentItem(keep.coerceIn(0, photos.size - 1), false); updateBars() }
    }

    private fun current() = photos.getOrNull(pager.currentItem)

    private fun currentImage(): ZoomImageView? {
        val rv = pager.getChildAt(0) as? RecyclerView ?: return null
        return (rv.findViewHolderForAdapterPosition(pager.currentItem) as? PageHolder)?.img
    }

    private var topBar: View? = null
    private var bottomBar: View? = null
    private var chromeHidden = false

    private lateinit var backdrop: View

    private fun View.pad(l: Int, t: Int, r: Int, b: Int) = setPadding(dp(l), dp(t), dp(r), dp(b))

    private fun saveInfoPref() = getSharedPreferences("flashcam", MODE_PRIVATE).edit().putBoolean("showInfo", showInfo).apply()

    /** Shot info slides up from the bottom. */
    private fun openInfo() {
        if (showInfo) return
        showInfo = true; saveInfoPref()
        if (chromeHidden) toggleChrome()
        infoPanel.alpha = 0f
        infoPanel.translationY = dp(40).toFloat()
        updateBars()   // loads the info, then makes the panel visible
        infoPanel.animate().alpha(1f).translationY(0f).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    /** With shot info open, a tap anywhere on the photo (or a swipe down) just closes it. */
    private fun closeInfo() {
        if (!showInfo) return
        showInfo = false; saveInfoPref()
        infoBtn.setTextColor(Color.WHITE)
        infoPanel.animate().alpha(0f).translationY(dp(40).toFloat()).setDuration(180)
            .withEndAction { infoPanel.visibility = View.GONE; infoPanel.alpha = 1f; infoPanel.translationY = 0f }.start()
    }

    /**
     * Swipe up = shot info. Swipe down = close info if it's open, otherwise shrink the photo
     * away and go back to the roll (it shows through behind, like Google Photos).
     */
    private fun verticalDrag(v: ZoomImageView, phase: Int, dy: Float, vy: Float) {
        val h = pager.height.coerceAtLeast(1).toFloat()
        val dismissing = !showInfo && dy > 0
        val layered = listOfNotNull(v, topBar, bottomBar)
        when (phase) {
            0, 1 -> {
                // draw the moving pieces from GPU layers while dragging, so each frame is cheap
                if (phase == 0) layered.forEach { it.setLayerType(View.LAYER_TYPE_HARDWARE, null) }
                v.animate().cancel()
                if (dismissing) {
                    // follow the finger, shrink a little, let the roll show through
                    val f = (dy / h).coerceIn(0f, 1f)
                    v.translationY = dy
                    v.scaleX = 1f - f * 0.35f; v.scaleY = v.scaleX
                    backdrop.alpha = 1f - f * 1.6f
                    listOfNotNull(topBar, bottomBar).forEach { it.alpha = if (chromeHidden) 0f else (1f - f * 4f).coerceAtLeast(0f) }
                } else {
                    // up (or down while info is open): a little give, then it settles
                    v.translationY = dy * 0.25f
                }
            }
            2 -> {
                val far = dp(110).toFloat(); val fast = dp(900).toFloat()
                when {
                    dismissing && (dy > far || vy > fast) -> {
                        v.animate().translationY(h).scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(180).start()
                        backdrop.animate().alpha(0f).setDuration(180).withEndAction {
                            finish(); overridePendingTransition(0, 0)
                        }.start()
                        return
                    }
                    !dismissing && showInfo && (dy > dp(50) || vy > fast) -> closeInfo()
                    !showInfo && (dy < -dp(50) || vy < -fast) -> openInfo()
                }
                v.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(200)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .withEndAction { layered.forEach { it.setLayerType(View.LAYER_TYPE_NONE, null) } }.start()
                backdrop.animate().alpha(1f).setDuration(200).start()
                if (!chromeHidden) listOfNotNull(topBar, bottomBar).forEach { it.animate().alpha(1f).setDuration(200).start() }
            }
        }
    }

    /** Tap the photo to hide or show all the buttons. */
    private fun toggleChrome() {
        chromeHidden = !chromeHidden
        listOfNotNull(topBar, bottomBar).forEach { v ->
            v.animate().cancel()
            if (chromeHidden) v.animate().alpha(0f).setDuration(180).withEndAction { v.visibility = View.INVISIBLE }.start()
            else { v.visibility = View.VISIBLE; v.animate().alpha(1f).setDuration(180).start() }
        }
    }

    private fun updateBars() {
        val p = current() ?: return
        numText.text = "%03d".format(p.number)
        val fav = Roll.isFavorite(this, p.id)
        heartIcon.icon = if (fav) Ui.Icon.HEART_FILLED else Ui.Icon.HEART
        heartIcon.color = if (fav) ORANGE else Color.WHITE
        heartIcon.invalidateSelf()
        burstControls?.visibility = if (p.burstKey != null) View.VISIBLE else View.GONE
        loopBtn.text = if (looping) "■ STOP" else "▶ PLAY"
        infoBtn.setTextColor(if (showInfo) ORANGE else Color.WHITE)
        if (showInfo) loadInfo(p) else infoPanel.visibility = View.GONE
    }

    private fun loadInfo(p: Roll.Photo) {
        loader.execute {
            val meta = PhotoMeta.read(this, p.uri)
            main.post {
                if (current()?.id != p.id || !showInfo) return@post
                infoPanel.removeAllViews()
                val rows = meta?.let { PhotoMeta.rows(it) } ?: emptyList()
                if (rows.isEmpty()) {
                    infoPanel.addView(small("NO SHOT INFO · TAKEN BEFORE v0.18", 0x80FFFFFF.toInt()))
                } else {
                    // two columns of KEY  value
                    rows.chunked(2).forEach { pair ->
                        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(3), 0, dp(3)) }
                        pair.forEach { (k, v) ->
                            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                            cell.addView(small(k, 0x73FFFFFF))
                            cell.addView(small(v, Color.WHITE).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f) })
                            line.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
                        }
                        if (pair.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                        infoPanel.addView(line)
                    }
                }
                infoPanel.visibility = View.VISIBLE
            }
        }
    }

    private fun small(text: String, color: Int) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        setTextColor(color)
        typeface = Typeface.MONOSPACE
        letterSpacing = 0.1f
    }

    // ---------- hold + slide to change exposure ----------

    private fun holdExposure(img: ZoomImageView, phase: Int, dy: Float) {
        when (phase) {
            0 -> {
                stopLoop()
                holdEv = 0f
                evRuler.ev = 0f; evRuler.visibility = View.VISIBLE
                evBox.text = "EXP\n+0.0 EV"; evBox.visibility = View.VISIBLE
            }
            1 -> {
                // full screen height = 6 EV (-3..+3)
                val e = (Math.round(dy / pager.height * 6f * 10f) / 10f).coerceIn(-3f, 3f)
                if (e != holdEv) {
                    holdEv = e
                    Haptics.tick(img)
                    evRuler.ev = e
                    evBox.text = "EXP\n" + (if (e > 0) "+" else "") + "%.1f EV".format(e)
                    img.colorFilter = if (e == 0f) null else android.graphics.ColorMatrixColorFilter(PhotoEdits.matrix(e))
                }
            }
            2 -> {
                evRuler.visibility = View.GONE
                evBox.visibility = View.GONE
                val p = current() ?: return
                val e = holdEv
                if (e == 0f) { img.colorFilter = null; return }
                loader.execute {
                    val ok = PhotoEdits.save(this, p.uri, PhotoEdits.matrix(e))
                    main.post {
                        if (!ok) android.widget.Toast.makeText(this, "Couldn't save exposure", android.widget.Toast.LENGTH_SHORT).show()
                        img.colorFilter = null
                        adapter.notifyItemChanged(pager.currentItem)
                    }
                }
            }
        }
    }

    // ---------- burst loop (flipbook of the 5 frames) ----------

    private var burstControls: View? = null

    private fun burstFrames(): List<Roll.Photo> {
        val key = current()?.burstKey ?: return emptyList()
        return photos.filter { it.burstKey == key }.sortedBy { it.name }
    }

    /** 1-2-3-4-5-4-3-2: plays back and forth so the loop has no jump. */
    private fun <T> boomerang(l: List<T>) = if (l.size < 3) l else l + l.subList(1, l.size - 1).reversed()

    private fun startLoop() {
        val frames = burstFrames()
        if (frames.size < 2) return
        looping = true; updateBars()
        val edge = resources.displayMetrics.heightPixels
        loader.execute {
            val bmps = boomerang(frames.mapNotNull { Roll.decodeSampled(this, it.uri, edge) })
            main.post {
                if (!looping) return@post
                loopFrames = bmps; loopIdx = 0
                main.post(loopTick)
            }
        }
    }

    private fun stopLoop() {
        if (!looping && loopFrames.isEmpty()) return
        looping = false
        main.removeCallbacks(loopTick)
        loopFrames = emptyList()
        updateBars()
        adapter.notifyItemChanged(pager.currentItem)  // restore the still frame
    }

    private var exporting = false

    /** Burst -> looping GIF saved to Pictures/Overnight/GIFs, then offer to share it. */
    private fun exportGif() {
        val frames = burstFrames()
        if (frames.size < 2 || exporting) return
        exporting = true
        gifBtn.text = "SAVING…"
        loader.execute {
            val uri = try {
                val bmps = frames.mapNotNull { Roll.decodeSampled(this, it.uri, 900) }
                val w = 540
                val h = bmps.first().let { w * it.height / it.width }
                val scaled = bmps.map { b -> Bitmap.createScaledBitmap(b, w, h, true).also { if (it !== b) b.recycle() } }
                val bytes = java.io.ByteArrayOutputStream().also { GifEncoder.encode(boomerang(scaled), LOOP_MS, it) }.toByteArray()
                scaled.forEach { it.recycle() }
                saveGif(bytes, "OVERNIGHT_${current()?.burstKey ?: System.currentTimeMillis()}.gif")
            } catch (t: Throwable) { null }
            main.post {
                exporting = false
                gifBtn.text = "SAVE GIF"
                if (uri == null) { toast("Couldn't make the GIF"); return@post }
                FlashDialog.show(this, "GIF saved", "In Pictures/Overnight/GIFs.",
                    listOf(FlashDialog.Option("Share", FlashDialog.Style.PRIMARY) {
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/gif")
                            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share GIF"))
                    }), cancel = "DONE")
            }
        }
    }

    private fun saveGif(bytes: ByteArray, name: String): android.net.Uri? {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/gif")
            if (android.os.Build.VERSION.SDK_INT >= 29) put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, Paths.GIFS_REL)
            else {
                @Suppress("DEPRECATION")
                val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), Paths.GIFS)
                dir.mkdirs()
                @Suppress("DEPRECATION")
                put(android.provider.MediaStore.Images.Media.DATA, java.io.File(dir, name).absolutePath)
            }
        }
        val uri = contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
        return uri
    }

    private fun toast(s: String) = android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()

    private fun label(text: String, color: Int) = Ui.text(this, text, Ui.scaled(15f), color)

    private inner class PageHolder(val img: ZoomImageView) : RecyclerView.ViewHolder(img)

    private inner class PageAdapter : RecyclerView.Adapter<PageHolder>() {
        override fun getItemCount() = photos.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageHolder {
            val v = ZoomImageView(this@ViewerActivity).apply {
                layoutParams = ViewGroup.LayoutParams(-1, -1)
                onTap = { if (showInfo) closeInfo() else toggleChrome() }
            }
            v.onHoldDrag = { phase, dy -> holdExposure(v, phase, dy) }
            v.onVerticalDrag = { phase, dy, vy -> verticalDrag(v, phase, dy, vy) }
            return PageHolder(v)
        }
        override fun onBindViewHolder(h: PageHolder, position: Int) {
            val p = photos[position]
            h.img.tag = p.id
            h.img.animate().cancel()
            h.img.translationY = 0f; h.img.scaleX = 1f; h.img.scaleY = 1f; h.img.alpha = 1f
            h.img.setImageDrawable(null)
            loader.execute {
                val bmp = Roll.decodeSampled(this@ViewerActivity, p.uri, 2400) ?: return@execute
                main.post { if (h.img.tag == p.id) h.img.setImageBitmap(bmp) }
            }
        }
    }
}
