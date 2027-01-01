package com.example.dualshelf

import android.app.Activity
import android.app.Presentation
import android.graphics.Color
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.*
import android.widget.*
import java.io.File
import java.util.concurrent.Executors

class ReaderActivity : Activity() {
    private val store by lazy { Store(this) }
    private lateinit var main: PageView
    private lateinit var modeBtn: Button
    private lateinit var zoomBtn: Button
    private lateinit var rot1Btn: Button
    private lateinit var rot2Btn: Button
    private lateinit var pageBadge: TextView
    private var second: OutputView? = null
    private var secondRotBtn: Button? = null
    private var presentation: Presentation? = null
    private var displaySize: Point? = null
    private var book: Book? = null
    private var isManga = false
    private var index = 0
    private var request = 0
    private val worker = Executors.newSingleThreadExecutor()
    private val path by lazy { intent.getStringExtra("path")!! }
    private var nextPage: android.graphics.Bitmap? = null
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun overlayButton(label: String, active: Boolean = false, onClick: () -> Unit): Button =
        glassButton(this, label, active).apply {
            // Keep overlay buttons non-focusable so controller D-pad always flips pages
            isFocusable = false
            isFocusableInTouchMode = false
            setOnClickListener { onClick() }
        }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        isManga = store.isManga

        main = PageView(this).apply {
            rotation = store.rotation1
            isFocusable = true
            isFocusableInTouchMode = true
            onTurn = { turn(it) }
            onBoxChanged = { updateSecond() }
        }

        modeBtn = overlayButton(if (isManga) "Manga" else "Comic", active = isManga) { toggleMode() }
        rot1Btn = overlayButton(rotLabel("↻", main.rotation), active = main.rotation != 0) { rotateMain() }
        rot2Btn = overlayButton(rotLabel("S2 ↻", store.rotation2), active = store.rotation2 != 0) { rotateSecond() }.apply {
            visibility = View.GONE
        }
        zoomBtn = overlayButton("Zoom", active = false) { toggle() }

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(modeBtn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            addView(rot2Btn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            addView(rot1Btn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            addView(zoomBtn, LinearLayout.LayoutParams(-2, -2))
        }

        pageBadge = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.argb(225, 255, 255, 255))
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.argb(72, 16, 16, 16))
                setStroke(maxOf(1, dp(1)), Color.argb(110, 255, 255, 255))
            }
            visibility = View.GONE
        }

        setContentView(FrameLayout(this).apply {
            addView(main, FrameLayout.LayoutParams(-1, -1))
            addView(pageBadge, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
                leftMargin = dp(10)
                bottomMargin = dp(10)
            })
            addView(controls, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(10)
                rightMargin = dp(10)
            })
        })
        main.requestFocus()

        val hasSaved = store.hasPage(path)
        val savedIndex = store.page(path)
        worker.execute {
            val opened = runCatching { Book.open(File(path)) }.getOrNull()
            runOnUiThread {
                if (opened == null || opened.count == 0) {
                    Toast.makeText(this, "Can't open this book (RAR5 isn't supported)", Toast.LENGTH_LONG).show()
                    finish()
                } else {
                    book = opened
                    index = if (hasSaved) {
                        savedIndex.coerceIn(0, opened.count - 1)
                    } else if (isManga) {
                        opened.count - 1
                    } else {
                        0
                    }
                    show()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val display = getSystemService(DisplayManager::class.java)
            .getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        if (display == null) {
            rot2Btn.visibility = View.GONE
            Toast.makeText(this, "No second screen found", Toast.LENGTH_LONG).show()
            return
        }
        @Suppress("DEPRECATION")
        val size = Point().also { display.getRealSize(it) }
        displaySize = size
        updateAspect()
        rot2Btn.visibility = View.VISIBLE
        refreshControlStyles()
        presentation = Presentation(this, display).also { pres ->
            val rot2 = store.rotation2
            val view = OutputView(pres.context).apply { rotation = rot2 }
            val btn = glassButton(pres.context, rotLabel("↻", rot2), active = rot2 != 0).apply {
                isFocusable = false
                isFocusableInTouchMode = false
                setOnClickListener { rotateSecond() }
            }
            second = view
            secondRotBtn = btn
            pres.setContentView(FrameLayout(pres.context).apply {
                addView(view, FrameLayout.LayoutParams(-1, -1))
                addView(btn, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(10)
                    rightMargin = dp(10)
                })
            })
            pres.show()
        }
        saveProgress()
        book?.let { updatePageBadge(index, it.count) }
        updateSecond()
    }

    override fun onPause() {
        saveProgress()
        super.onPause()
    }

    override fun onStop() {
        saveProgress()
        presentation?.dismiss()
        presentation = null
        second = null
        secondRotBtn = null
        displaySize = null
        super.onStop()
    }

    override fun onDestroy() {
        worker.execute { book?.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun rotLabel(prefix: String, deg: Int) = if (deg == 0) prefix else "$prefix $deg°"

    private fun refreshControlStyles() {
        modeBtn.text = if (isManga) "Manga" else "Comic"
        styleGlassButton(modeBtn, isManga)
        rot1Btn.text = rotLabel("↻", main.rotation)
        styleGlassButton(rot1Btn, main.rotation != 0)
        val rot2 = store.rotation2
        rot2Btn.text = rotLabel("S2 ↻", rot2)
        styleGlassButton(rot2Btn, rot2 != 0)
        secondRotBtn?.let {
            it.text = rotLabel("↻", rot2)
            styleGlassButton(it, rot2 != 0)
        }
        styleGlassButton(zoomBtn, main.zooming)
    }

    private fun updateAspect() {
        val size = displaySize ?: return
        val rot2 = store.rotation2
        val landscapeSwap = (rot2 == 90 || rot2 == 270)
        val w = if (landscapeSwap) size.y else size.x
        val h = if (landscapeSwap) size.x else size.y
        if (w > 0 && h > 0) main.aspect = w.toFloat() / h
    }

    private fun rotateMain() {
        val next = normalizeDeg(main.rotation + 90)
        store.rotation1 = next
        main.rotation = next
        refreshControlStyles()
    }

    private fun rotateSecond() {
        val next = normalizeDeg(store.rotation2 + 90)
        store.rotation2 = next
        second?.rotation = next
        updateAspect()
        refreshControlStyles()
        updateSecond()
    }

    private fun toggleMode() {
        val b = book
        isManga = !isManga
        store.isManga = isManga
        if (b != null) {
            // Jump to the opposite start cover if user just opened the book at page 0 / last page
            if (isManga && index == 0) index = b.count - 1
            else if (!isManga && index == b.count - 1) index = 0
        }
        refreshControlStyles()
        Toast.makeText(
            this,
            if (isManga) "Manga mode (back → front)" else "Comic mode (front → back)",
            Toast.LENGTH_SHORT
        ).show()
        show()
    }

    private fun companionIndex(i: Int, total: Int): Int? {
        if (second == null || main.zooming) return null
        val other = if (isManga) i - 1 else i + 1
        return other.takeIf { it in 0 until total }
    }

    private fun saveProgress() {
        val b = book ?: return
        val i = index.coerceIn(0, b.count - 1)
        val other = companionIndex(i, b.count)
        val reachedEnd: Boolean
        val pct: Float
        if (isManga) {
            val furthest = other ?: i
            reachedEnd = furthest <= 0
            pct = ((b.count - furthest).toFloat() / b.count).coerceIn(0f, 1f)
        } else {
            val furthest = other ?: i
            reachedEnd = furthest >= b.count - 1
            pct = ((furthest + 1).toFloat() / b.count).coerceIn(0f, 1f)
        }
        store.setPage(path, i, b.count, reachedEnd, pct)
    }

    private fun updatePageBadge(i: Int, total: Int) {
        val other = companionIndex(i, total)
        val pageText = if (other != null) "${i + 1}–${other + 1} / $total" else "${i + 1} / $total"
        val done = if (store.isRead(path)) " ✓" else ""
        pageBadge.text = "$pageText$done"
        pageBadge.visibility = View.VISIBLE
    }

    private fun show() {
        val b = book ?: return
        val i = index.coerceIn(0, b.count - 1)
        index = i
        saveProgress()
        updatePageBadge(i, b.count)
        val secondIdx = if (isManga) i - 1 else i + 1
        val id = ++request
        worker.execute {
            if (id != request) return@execute
            // Decoded larger than the screen so zoomed text stays sharp
            val a = runCatching { b.page(i, 3200) }.getOrNull()
            val c = if (secondIdx in 0 until b.count) runCatching { b.page(secondIdx, 3200) }.getOrNull() else null
            runOnUiThread {
                if (id != request) return@runOnUiThread
                nextPage = c
                main.page = a
                updateSecond()
            }
        }
    }

    private fun updateSecond() {
        val view = second ?: return
        view.page = if (main.zooming) main.page else nextPage
        view.crop = if (main.zooming) main.box else null
        view.rotation = store.rotation2
        view.invalidate()
    }

    private fun toggle() {
        main.zooming = !main.zooming
        refreshControlStyles()
        saveProgress()
        book?.let { updatePageBadge(index, it.count) }
        updateSecond()
    }

    /**
     * Advances reading direction (+1 forward, -1 back).
     * Comic mode moves front-to-back (0 -> count-1); Manga mode moves back-to-front (count-1 -> 0).
     * Two pages per turn normally; one while zooming so no page gets skipped.
     */
    private fun turn(direction: Int) {
        val b = book ?: return
        val step = if (main.zooming) 1 else 2
        val delta = if (isManga) -direction * step else direction * step
        val to = (index + delta).coerceIn(0, b.count - 1)
        if (to != index) {
            index = to
            show()
        }
    }

    override fun onKeyDown(key: Int, e: KeyEvent): Boolean {
        when (key) {
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (e.repeatCount == 0) turn(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (e.repeatCount == 0) turn(1)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_Y -> {
                if (e.repeatCount == 0) toggle()
                return true
            }
            else -> return super.onKeyDown(key, e)
        }
    }
}
