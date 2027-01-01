package com.example.dualshelf

import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.AbsListView
import android.widget.GridView
import kotlin.math.hypot

/**
 * Computes a matrix that maps [src] (in bitmap pixels), rotated clockwise by [rotationDeg]
 * (0/90/180/270) around its center, to fit centered inside a [dstW] x [dstH] view.
 */
private fun fitRotatedMatrix(src: RectF, rotationDeg: Int, dstW: Float, dstH: Float, out: Matrix) {
    out.reset()
    if (src.isEmpty || dstW <= 0f || dstH <= 0f) return
    val rot = normalizeDeg(rotationDeg)
    val rotated = RectF(src)
    Matrix().apply { setRotate(rot.toFloat(), src.centerX(), src.centerY()) }.mapRect(rotated)
    val scale = minOf(dstW / rotated.width(), dstH / rotated.height())
    out.setTranslate(-src.centerX(), -src.centerY())
    out.postRotate(rot.toFloat())
    out.postScale(scale, scale)
    out.postTranslate(dstW / 2f, dstH / 2f)
}

/** Computes max view-space pan offsets so a rotated, scaled page stays within the viewport. */
private fun clampViewPan(
    src: RectF,
    base: Matrix,
    scale: Float,
    viewW: Float,
    viewH: Float,
    panX: Float,
    panY: Float,
    outRect: RectF
): Pair<Float, Float> {
    outRect.set(src)
    base.mapRect(outRect)
    val scaledW = outRect.width() * scale
    val scaledH = outRect.height() * scale
    val maxX = maxOf(0f, (scaledW - viewW) / 2f)
    val maxY = maxOf(0f, (scaledH - viewH) / 2f)
    return panX.coerceIn(-maxX, maxX) to panY.coerceIn(-maxY, maxY)
}

/** Screen 2: draws a whole page (with free pinch-to-zoom when not using zoom window), or [crop]. */
class OutputView(c: Context) : View(c) {
    var page: Bitmap? = null
        set(v) {
            if (field !== v) resetZoom()
            field = v
            invalidate()
        }
    var crop: RectF? = null
        set(v) {
            if (v != null && field == null) resetZoom()
            field = v
            invalidate()
        }
    var rotation = 0
        set(v) {
            val norm = normalizeDeg(v)
            if (field != norm) resetZoom()
            field = norm
            invalidate()
        }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val base = Matrix()
    private val m = Matrix()
    private val tmpRect = RectF()
    private val srcRect = RectF()
    private var viewScale = 1f
    private var panX = 0f
    private var panY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var panning = false
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            if (crop != null || page == null) return false
            applyFocalZoom(d.scaleFactor, d.focusX, d.focusY)
            return true
        }
        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (viewScale <= 1.02f) resetZoom()
        }
    })
    private val doubleTap = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (crop != null || page == null) return false
            if (viewScale > 1.02f) resetZoom()
            return true
        }
    })

    private fun resetZoom() {
        viewScale = 1f
        panX = 0f
        panY = 0f
        invalidate()
    }

    private fun applyFocalZoom(factor: Float, fx: Float, fy: Float) {
        val b = page ?: return
        val oldS = viewScale
        val newS = (viewScale * factor).coerceIn(1f, 5f)
        val ratio = newS / oldS
        val cx = width / 2f
        val cy = height / 2f
        viewScale = newS
        panX = (fx - cx) * (1f - ratio) + panX * ratio
        panY = (fy - cy) * (1f - ratio) + panY * ratio
        srcRect.set(0f, 0f, b.width.toFloat(), b.height.toFloat())
        fitRotatedMatrix(srcRect, rotation, width.toFloat(), height.toFloat(), base)
        val clamped = clampViewPan(srcRect, base, viewScale, width.toFloat(), height.toFloat(), panX, panY, tmpRect)
        panX = clamped.first
        panY = clamped.second
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val b = page ?: return
        val src = crop ?: RectF(0f, 0f, b.width.toFloat(), b.height.toFloat())
        fitRotatedMatrix(src, rotation, width.toFloat(), height.toFloat(), base)
        m.set(base)
        if (crop == null && viewScale > 1f) {
            m.postScale(viewScale, viewScale, width / 2f, height / 2f)
            m.postTranslate(panX, panY)
        }
        canvas.save()
        canvas.concat(m)
        canvas.clipRect(src)
        canvas.drawBitmap(b, 0f, 0f, paint)
        canvas.restore()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (crop != null || page == null) return false
        pinch.onTouchEvent(e)
        doubleTap.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x; lastY = e.y
                panning = viewScale > 1.02f
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                panning = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount == 1 && !pinch.isInProgress && panning && viewScale > 1.02f) {
                    val b = page ?: return true
                    srcRect.set(0f, 0f, b.width.toFloat(), b.height.toFloat())
                    fitRotatedMatrix(srcRect, rotation, width.toFloat(), height.toFloat(), base)
                    val clamped = clampViewPan(
                        srcRect, base, viewScale, width.toFloat(), height.toFloat(),
                        panX + (e.x - lastX), panY + (e.y - lastY), tmpRect
                    )
                    panX = clamped.first
                    panY = clamped.second
                    invalidate()
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                panning = false
            }
        }
        return true
    }
}

/** Screen 1: the page (with rotation + free pinch-to-zoom), plus the movable zoom window in page pixels. */
class PageView(c: Context) : View(c) {
    var page: Bitmap? = null
        set(v) {
            if (field !== v) resetViewZoom()
            field = v
            fit()
            invalidate()
        }
    var zooming = false
        set(v) {
            if (field != v) resetViewZoom()
            field = v
            fit()
            invalidate()
        }
    var rotation = 0
        set(v) {
            val norm = normalizeDeg(v)
            if (field != norm) resetViewZoom()
            field = norm
            fit()
            invalidate()
        }
    var aspect = 16f / 9f
        set(v) {
            if (v > 0f && field != v) {
                field = v
                if (!box.isEmpty) resize(box.width(), true)
            }
        }
    val box = RectF()
    var onBoxChanged: () -> Unit = {}
    var onTurn: (Int) -> Unit = {}

    private val baseToView = Matrix()
    private val toView = Matrix()
    private val invToView = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.CYAN }
    private val handle = 28 * resources.displayMetrics.density
    private var mode = 0 // 0 none, 1 move box, 2 resize box, 3 pan zoomed page
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var didPinch = false
    private var viewScale = 1f
    private var panX = 0f
    private var panY = 0f
    private val ptCur = FloatArray(2)
    private val ptLast = FloatArray(2)
    private val handlePt = FloatArray(2)
    private val tmpRect = RectF()
    private val pageRect = RectF()
    private val pinch = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            didPinch = true
            if (zooming) {
                resize(box.width() * d.scaleFactor, true)
            } else {
                applyFocalZoom(d.scaleFactor, d.focusX, d.focusY)
            }
            return true
        }
        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (!zooming && viewScale <= 1.02f) {
                resetViewZoom()
                fit()
                invalidate()
            }
        }
    })
    private val doubleTap = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (!zooming && viewScale > 1.02f) {
                resetViewZoom()
                fit()
                invalidate()
                return true
            }
            return false
        }
    })

    private fun resetViewZoom() {
        viewScale = 1f
        panX = 0f
        panY = 0f
    }

    private fun applyFocalZoom(factor: Float, fx: Float, fy: Float) {
        val b = page ?: return
        val oldS = viewScale
        val newS = (viewScale * factor).coerceIn(1f, 5f)
        val ratio = newS / oldS
        val cx = width / 2f
        val cy = height / 2f
        viewScale = newS
        panX = (fx - cx) * (1f - ratio) + panX * ratio
        panY = (fy - cy) * (1f - ratio) + panY * ratio
        pageRect.set(0f, 0f, b.width.toFloat(), b.height.toFloat())
        val clamped = clampViewPan(pageRect, baseToView, viewScale, width.toFloat(), height.toFloat(), panX, panY, tmpRect)
        panX = clamped.first
        panY = clamped.second
        updateToView()
        invalidate()
    }

    private fun updateToView() {
        toView.set(baseToView)
        if (!zooming && viewScale > 1f) {
            toView.postScale(viewScale, viewScale, width / 2f, height / 2f)
            toView.postTranslate(panX, panY)
        }
        if (!toView.invert(invToView)) invToView.reset()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = fit()

    private fun fit() {
        val b = page ?: return
        pageRect.set(0f, 0f, b.width.toFloat(), b.height.toFloat())
        fitRotatedMatrix(pageRect, rotation, width.toFloat(), height.toFloat(), baseToView)
        if (!zooming && viewScale > 1f) {
            val clamped = clampViewPan(pageRect, baseToView, viewScale, width.toFloat(), height.toFloat(), panX, panY, tmpRect)
            panX = clamped.first
            panY = clamped.second
        }
        updateToView()
        if (box.isEmpty) { // first use: half the page width, at the top
            val w = b.width / 2f
            box.set(w / 2, 0f, w * 1.5f, w / aspect)
        }
        resize(box.width(), true)
    }

    /** Keeps the screen 2 shape and stays on the page. */
    private fun resize(want: Float, fromCenter: Boolean) {
        val b = page ?: return
        val max = minOf(b.width.toFloat(), b.height * aspect)
        val w = want.coerceIn(max / 10, max)
        val h = w / aspect
        val x = if (fromCenter) box.centerX() - w / 2 else box.left
        val y = if (fromCenter) box.centerY() - h / 2 else box.top
        box.set(x, y, x + w, y + h)
        clamp()
    }

    private fun clamp() {
        val b = page ?: return
        box.offset(
            box.left.coerceIn(0f, maxOf(0f, b.width - box.width())) - box.left,
            box.top.coerceIn(0f, maxOf(0f, b.height - box.height())) - box.top
        )
        onBoxChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val b = page ?: return
        canvas.drawBitmap(b, toView, paint)
        if (!zooming) return
        val r = RectF(box).also { toView.mapRect(it) }
        line.style = Paint.Style.STROKE
        line.strokeWidth = handle / 8
        canvas.drawRect(r, line)
        handlePt[0] = box.right
        handlePt[1] = box.bottom
        toView.mapPoints(handlePt)
        line.style = Paint.Style.FILL
        canvas.drawCircle(handlePt[0], handlePt[1], handle / 2, line)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        if (!zooming) doubleTap.onTouchEvent(e)
        val r = RectF(box).also { toView.mapRect(it) }
        handlePt[0] = box.right
        handlePt[1] = box.bottom
        toView.mapPoints(handlePt)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                didPinch = false
                mode = when {
                    zooming && hypot(e.x - handlePt[0], e.y - handlePt[1]) < handle -> 2
                    zooming && r.contains(e.x, e.y) -> 1
                    !zooming && viewScale > 1.02f -> 3
                    else -> 0
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                mode = 0; downX = -1000f
            }
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && !pinch.isInProgress && mode != 0) {
                if (mode == 3) {
                    val b = page ?: return true
                    pageRect.set(0f, 0f, b.width.toFloat(), b.height.toFloat())
                    val clamped = clampViewPan(
                        pageRect, baseToView, viewScale, width.toFloat(), height.toFloat(),
                        panX + (e.x - lastX), panY + (e.y - lastY), tmpRect
                    )
                    panX = clamped.first
                    panY = clamped.second
                    updateToView()
                    invalidate()
                } else {
                    ptCur[0] = e.x; ptCur[1] = e.y
                    ptLast[0] = lastX; ptLast[1] = lastY
                    invToView.mapPoints(ptCur)
                    invToView.mapPoints(ptLast)
                    if (mode == 1) {
                        box.offset(ptCur[0] - ptLast[0], ptCur[1] - ptLast[1])
                        clamp()
                    } else if (mode == 2) {
                        val want = maxOf(ptCur[0] - box.left, (ptCur[1] - box.top) * aspect)
                        resize(want, false)
                    }
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                if (!didPinch && mode == 0 && hypot(e.x - downX, e.y - downY) < handle / 2)
                    onTurn(if (e.x > width / 2) 1 else -1)
                mode = 0
            }
            MotionEvent.ACTION_CANCEL -> mode = 0
        }
        return true
    }
}

/** Crisp green circular checkmark badge overlaid on completed comic covers. */
class CheckBadgeView(c: Context) : View(c) {
    private val circle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(46, 158, 91) }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val r = s * 0.46f
        border.strokeWidth = s * 0.08f
        tick.strokeWidth = s * 0.13f
        canvas.drawCircle(cx, cy, r, circle)
        canvas.drawCircle(cx, cy, r, border)
        path.reset()
        path.moveTo(cx - r * 0.42f, cy + r * 0.04f)
        path.lineTo(cx - r * 0.10f, cy + r * 0.36f)
        path.lineTo(cx + r * 0.44f, cy - r * 0.28f)
        canvas.drawPath(path, tick)
    }
}

/** Crisp stylized folder silhouette shown for empty subfolders or while loading a preview. */
class FolderIconView(c: Context) : View(c) {
    private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(184, 134, 62) }
    private val frontPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(226, 174, 86) }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(110, 255, 240, 200)
    }
    private val backPath = Path()
    private val frontRect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = minOf(w, h) * 0.12f
        val left = pad
        val right = w - pad
        val bottom = h - pad * 0.5f
        val boxH = (right - left) * 0.72f
        val top = (bottom - boxH).coerceAtLeast(pad)
        val tabH = (bottom - top) * 0.22f
        val tabW = (right - left) * 0.42f
        val rad = (right - left) * 0.08f
        strokePaint.strokeWidth = maxOf(1f, minOf(w, h) * 0.02f)

        backPath.reset()
        backPath.addRoundRect(left, top, left + tabW, top + tabH + rad, rad, rad, Path.Direction.CW)
        backPath.addRoundRect(left, top + tabH * 0.65f, right, bottom, rad, rad, Path.Direction.CW)
        canvas.drawPath(backPath, backPaint)

        frontRect.set(left, top + tabH * 1.15f, right, bottom)
        canvas.drawRoundRect(frontRect, rad, rad, frontPaint)
        canvas.drawRoundRect(frontRect, rad, rad, strokePaint)
    }
}

/**
 * GridView that draws either the default wood shelf color or a custom repeating background
 * image that scrolls seamlessly with the book list.
 */
class ScrollingShelfGridView(c: Context) : GridView(c) {
    private val defaultBg = Color.rgb(58, 38, 24)
    private val bgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint().apply { color = Color.argb(55, 0, 0, 0) }
    private val shaderMatrix = Matrix()
    private var shader: BitmapShader? = null
    private var tileW = 0f
    private var tileH = 0f
    private var lastBmpW = 0
    private var lastViewW = 0

    var bgBitmap: Bitmap? = null
        set(v) {
            field = v
            shader = null
            lastBmpW = 0
            lastViewW = 0
            invalidate()
        }

    init {
        setWillNotDraw(false)
        setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                if (bgBitmap != null) postInvalidateOnAnimation()
            }
        })
    }

    private fun ensureShader(bmp: Bitmap, viewW: Int) {
        if (shader != null && lastBmpW == bmp.width && lastViewW == viewW) return
        lastBmpW = bmp.width
        lastViewW = viewW
        val tileBothAxes = bmp.width < viewW / 2
        shader = BitmapShader(
            bmp,
            if (tileBothAxes) Shader.TileMode.REPEAT else Shader.TileMode.CLAMP,
            Shader.TileMode.REPEAT
        )
        if (tileBothAxes) {
            tileW = bmp.width.toFloat()
            tileH = bmp.height.toFloat()
        } else {
            val scale = viewW.toFloat() / bmp.width.toFloat()
            tileW = viewW.toFloat()
            tileH = bmp.height.toFloat() * scale
        }
        bgPaint.shader = shader
    }

    private fun verticalScrollOffset(): Float {
        val first = getChildAt(0) ?: return 0f
        val cols = numColumns.coerceAtLeast(1)
        val rowHeight = first.height + verticalSpacing
        if (rowHeight <= 0) return 0f
        val rowIdx = firstVisiblePosition / cols
        return (rowIdx * rowHeight - (first.top - paddingTop)).toFloat()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val bmp = bgBitmap
        if (bmp == null || bmp.isRecycled || width <= 0 || height <= 0) {
            canvas.drawColor(defaultBg)
        } else {
            ensureShader(bmp, width)
            val s = shader
            if (s != null && tileH > 0f && tileW > 0f) {
                val scale = tileW / bmp.width.toFloat()
                val rawOffY = verticalScrollOffset()
                var modY = rawOffY % tileH
                if (modY < 0f) modY += tileH
                shaderMatrix.reset()
                shaderMatrix.postScale(scale, scale)
                shaderMatrix.postTranslate(0f, -modY)
                s.setLocalMatrix(shaderMatrix)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            } else {
                canvas.drawColor(defaultBg)
            }
        }
        super.dispatchDraw(canvas)
    }
}

