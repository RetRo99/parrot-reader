package com.retro99.reader.ui.pen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import com.github.barteksc.pdfviewer.PDFView
import com.github.barteksc.pdfviewer.listener.OnDrawListener
import com.retro99.reader.domain.pen.BuildBackoff
import com.retro99.reader.domain.pen.GestureOutcome
import com.retro99.reader.domain.pen.GestureState
import com.retro99.reader.domain.pen.PagePlacement
import com.retro99.reader.domain.pen.PagePlacements
import com.retro99.reader.domain.pen.PenAction
import com.retro99.reader.domain.pen.PenBitmapPlan
import com.retro99.reader.domain.pen.PenBoard
import com.retro99.reader.domain.pen.PenGesture
import com.retro99.reader.domain.pen.PenInputPolicy
import com.retro99.reader.domain.pen.PenOp
import com.retro99.reader.domain.pen.PenStroke
import com.retro99.reader.domain.pen.PenStrokeRepository
import com.retro99.reader.domain.pen.PenWriteQueue
import com.retro99.reader.domain.pen.PointerKind
import com.retro99.reader.domain.pen.StrokeEraser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.abs

/**
 * Ink on the pages of a PDF shown by Readium's PDFium view. Strokes are drawn in the PDF view's own
 * draw pass ([drawListener]: the canvas is at the page's corner, [pageWidth] wide at the current
 * zoom), so they follow every scroll and zoom; touches are turned into page-normalised points with
 * the placement each page had when it was last drawn. Strokes are saved on every pen-up, erase,
 * undo and redo, in order, by the book's [PenWriteQueue] (which outlives the reader, retries a failed write
 * and is flushed whenever the screen pauses or stops).
 */
internal class PdfPenController(
    private val bookUuid: String,
    private val repository: PenStrokeRepository,
    private val mode: PenMode,
    private val density: Float,
) {
    // Each frame's traversal starts a new draw pass: placements of an older pass are dropped on the first page drawn.
    private val passStart = android.view.ViewTreeObserver.OnPreDrawListener {
        placements.beginPass()
        true
    }
    var pdfView: PDFView? = null
        set(value) {
            if (field === value) return
            field?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(passStart)
            field = value
            value?.viewTreeObserver?.takeIf { it.isAlive }?.addOnPreDrawListener(passStart)
        }

    /** Null until the stored strokes are read. */
    private var board: PenBoard? = null

    /** Page (1-based) -> where it was drawn in the latest draw pass, in the PDF view's pixels. */
    private val placements = PagePlacements()
    private var gesturePlacement: PagePlacement? = null

    private class CachedPath(val path: Path, val aspect: Float)

    // Unit space is the page width; the cache holds the path of a stroke whatever the zoom.
    private val pathCache = object : LinkedHashMap<String, CachedPath>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedPath>) = size > MAX_CACHED_PATHS
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val clip = Rect()

    /**
     * A page with many strokes is drawn from a bitmap of its ink (built off the main thread), because
     * thousands of vector paths every frame is too slow; pages with few strokes stay crisp vectors.
     */
    private class PageBitmap(val bitmap: Bitmap, var revision: Int)

    private val bitmaps = object : LinkedHashMap<Int, PageBitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, PageBitmap>): Boolean {
            val evict = size > MAX_BITMAPS
            if (evict) eldest.value.bitmap.recycle()
            return evict
        }
    }
    private val building = HashSet<Int>()
    private val backoff = BuildBackoff()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val buildScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())
    private var closed = false

    /** Set once the stored strokes are read; every change goes through it. */
    private var queue: PenWriteQueue? = null

    // The gesture in hand.
    private val gesture = PenGesture()
    private var pointerId = -1
    private var live = FloatArray(256)
    private var liveCount = 0
    private val erasing = LinkedHashSet<String>()

    val drawListener = OnDrawListener { canvas, pageWidth, pageHeight, displayedPage ->
        drawPage(canvas, pageWidth, pageHeight, displayedPage + 1)
    }

    init {
        mode.undo = {
            board?.undo()?.let(::persist)
            refresh()
        }
        mode.redo = {
            board?.redo()?.let(::persist)
            refresh()
        }
        repository.onWriteError = { e -> Log.e(TAG, "pen strokes not stored, kept in memory for retry", e) }
    }

    suspend fun load() {
        val strokes = try {
            queue = repository.writer(bookUuid)
            // The repository waits for what an earlier screen of this book was still writing.
            withContext(Dispatchers.IO) { repository.load(bookUuid) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "pen strokes not loaded", e)
            mode.loadFailed = true
            emptyList()
        }
        board = PenBoard(strokes)
        refresh()
    }

    suspend fun observeStore() {
        repository.observeChangesForBook(bookUuid)
            .conflate()
            .catch { error -> Log.e(TAG, "pen stroke observation failed", error) }
            .collect { refreshFromStore() }
    }

    private suspend fun refreshFromStore() {
        val board = board ?: return
        try {
            // The board takes its ids before the read: only those may be dropped as deleted elsewhere (QA-BUG-2216).
            board.refreshFromRead { withContext(Dispatchers.IO) { repository.load(bookUuid) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "pen strokes not refreshed", e)
            return
        }
        refresh()
    }

    /**
     * Stores everything drawn so far before the process can be killed (the screen paused or stopped).
     * Blocks the caller for the few milliseconds a write takes, never longer than [FLUSH_TIMEOUT_MS].
     */
    fun flush() {
        val queue = queue ?: return
        val stored = runBlocking { queue.flush(FLUSH_TIMEOUT_MS) }
        if (!stored) Log.w(TAG, "pen strokes still waiting to be stored")
    }

    /** The reader closed: the book's queue keeps what it was given (and retries it) after this. */
    fun close() {
        closed = true
        pdfView = null
        buildScope.cancel()
        bitmaps.values.forEach { it.bitmap.recycle() }
        bitmaps.clear()
        mode.undo = {}
        mode.redo = {}
    }

    private fun persist(ops: List<PenOp>) {
        if (ops.isNotEmpty()) queue?.enqueue(ops)
    }

    private fun refresh() {
        mode.canUndo = board?.canUndo == true
        mode.canRedo = board?.canRedo == true
        pdfView?.invalidate()
    }

    // ---- drawing ----

    private fun drawPage(canvas: Canvas, pageWidth: Float, pageHeight: Float, page: Int) {
        // The canvas was translated to the page's corner, so the view's own clip shows where that is.
        canvas.getClipBounds(clip)
        // A page missing from the newest draw pass is gone.
        placements.record(
            page, PagePlacement(-clip.left.toFloat(), -clip.top.toFloat(), pageWidth, pageHeight),
        )
        val board = board ?: return
        val strokes = board.strokes(page)
        val drawingLive = gesture.state == GestureState.Drawing && gesture.page == page && liveCount > 0
        if (strokes.isEmpty() && !drawingLive) return
        val aspect = pageHeight / pageWidth
        // A page whose bitmap cannot be built is drawn as vectors until the backoff passes.
        val cached = strokes.size > VECTOR_LIMIT && !backoff.blocked(page, SystemClock.elapsedRealtime())
        if (cached) drawCached(canvas, page, strokes, board.revision(page), pageWidth, pageHeight)
        val saved = canvas.save()
        canvas.scale(pageWidth, pageWidth)
        // What the view shows of this page, in page-width units, to skip strokes off screen.
        val left = clip.left / pageWidth
        val right = clip.right / pageWidth
        val top = clip.top / pageWidth
        val bottom = clip.bottom / pageWidth
        if (!cached) for (stroke in strokes) {
            val b = stroke.bounds
            val margin = stroke.width
            if (b.maxX + margin < left || b.minX - margin > right ||
                b.maxY * aspect + margin < top || b.minY * aspect - margin > bottom
            ) {
                continue
            }
            paint.color = stroke.color.toInt()
            paint.alpha = if (stroke.id in erasing) 70 else 255
            paint.strokeWidth = stroke.width
            canvas.drawPath(pathFor(stroke, aspect), paint)
        }
        if (drawingLive) {
            paint.color = mode.color.toInt()
            paint.alpha = 255
            paint.strokeWidth = mode.width.fraction
            canvas.drawPath(buildPath(live, liveCount, aspect), paint)
        }
        canvas.restoreToCount(saved)
    }

    private fun drawCached(canvas: Canvas, page: Int, strokes: List<PenStroke>, revision: Int, w: Float, h: Float) {
        val entry = bitmaps[page]?.takeIf { !it.bitmap.isRecycled }
        if (entry != null) canvas.drawBitmap(entry.bitmap, null, RectF(0f, 0f, w, h), bitmapPaint)
        if (entry?.revision == revision || !building.add(page)) return
        val snapshot = strokes.toList()
        val aspect = h / w
        val size = PenBitmapPlan.size(w, aspect, backoff.shrink())
        buildScope.launch {
            val startedAt = System.nanoTime()
            var bitmap: Bitmap? = null
            var failure: Throwable? = null
            try {
                bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                val c = Canvas(bitmap)
                c.scale(size.width.toFloat(), size.width.toFloat())
                val p = inkPaint()
                for (stroke in snapshot) drawStroke(c, p, stroke, size.height.toFloat() / size.width)
            } catch (e: CancellationException) {
                bitmap?.recycle()
                throw e
            } catch (t: Throwable) {
                // OutOfMemoryError included: nothing here may leave the page marked as building.
                failure = t
                bitmap?.recycle()
                bitmap = null
            }
            val built = bitmap
            if (failure == null) {
                Log.d(TAG, "page $page: ${snapshot.size} strokes cached as ${size.width}x${size.height} in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
            } else {
                Log.w(TAG, "page $page: ink bitmap ${size.width}x${size.height} failed, drawing vectors for now", failure)
            }
            main.post {
                building.remove(page)
                if (closed) {
                    built?.recycle()
                    return@post
                }
                if (built != null) {
                    backoff.succeeded(page)
                    bitmaps.put(page, PageBitmap(built, revision))?.bitmap?.recycle()
                } else {
                    backoff.failed(page, SystemClock.elapsedRealtime(), outOfMemory = failure is OutOfMemoryError)
                }
                pdfView?.invalidate()
            }
        }
    }

    private fun inkPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun drawStroke(canvas: Canvas, paint: Paint, stroke: PenStroke, aspect: Float) {
        paint.color = stroke.color.toInt()
        paint.strokeWidth = stroke.width
        canvas.drawPath(buildPath(stroke.points, stroke.pointCount, aspect), paint)
    }

    /** The stroke just drawn goes onto the page's bitmap too, so a dense page does not rebuild on every stroke. */
    private fun appendToBitmap(page: Int, stroke: PenStroke, revisionBefore: Int, revisionAfter: Int) {
        val entry = bitmaps[page] ?: return
        if (entry.revision != revisionBefore) return
        val bmp = entry.bitmap
        try {
            if (bmp.isRecycled || !bmp.isMutable) throw IllegalStateException("ink bitmap not usable")
            val c = Canvas(bmp)
            c.scale(bmp.width.toFloat(), bmp.width.toFloat())
            drawStroke(c, inkPaint(), stroke, bmp.height.toFloat() / bmp.width)
            entry.revision = revisionAfter
        } catch (e: Exception) {
            // The page's ink is rebuilt from the board on the next draw.
            Log.w(TAG, "page $page: stroke not added to the ink bitmap", e)
            bitmaps.remove(page)?.bitmap?.recycle()
        }
    }

    private fun pathFor(stroke: PenStroke, aspect: Float): Path {
        val cached = pathCache[stroke.id]
        if (cached != null && abs(cached.aspect - aspect) < 0.01f) return cached.path
        return buildPath(stroke.points, stroke.pointCount, aspect).also { pathCache[stroke.id] = CachedPath(it, aspect) }
    }

    private fun buildPath(points: FloatArray, count: Int, aspect: Float): Path {
        val path = Path()
        if (count == 0) return path
        var px = points[0]
        var py = points[1] * aspect
        path.moveTo(px, py)
        for (i in 1 until count) {
            val x = points[2 * i]
            val y = points[2 * i + 1] * aspect
            path.quadTo(px, py, (px + x) / 2, (py + y) / 2)
            px = x
            py = y
        }
        path.lineTo(px, py) // a single point is a dot, through the round cap
        return path
    }

    // ---- input ----

    fun onTouch(view: View, e: MotionEvent): Boolean = when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> down(view, e)
        MotionEvent.ACTION_MOVE -> {
            if (gesture.state == GestureState.Drawing || gesture.state == GestureState.Erasing) move(e)
            gesture.state != GestureState.Idle
        }
        MotionEvent.ACTION_POINTER_UP -> {
            // The finger that draws lifted: the stroke is done; the rest of the touch is nobody's.
            if (e.getPointerId(e.actionIndex) == pointerId) finish()
            gesture.state != GestureState.Idle
        }
        MotionEvent.ACTION_UP -> {
            val claimed = gesture.state != GestureState.Idle
            if (claimed) finish()
            gesture.reset()
            claimed
        }
        MotionEvent.ACTION_CANCEL -> {
            cancel()
            true
        }
        else -> gesture.state != GestureState.Idle // a second finger on the page while one draws
    }

    private fun down(view: View, e: MotionEvent): Boolean {
        if (!mode.active) return false
        val kind = when (e.getToolType(0)) {
            MotionEvent.TOOL_TYPE_STYLUS -> PointerKind.Stylus
            MotionEvent.TOOL_TYPE_ERASER -> PointerKind.StylusEraser
            MotionEvent.TOOL_TYPE_MOUSE -> PointerKind.Mouse
            else -> PointerKind.Finger
        }
        val action = PenInputPolicy.action(
            kind, mode.tool, mode.stylusSeen, stylusButton = (e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0,
        )
        if (kind == PointerKind.Stylus || kind == PointerKind.StylusEraser) mode.stylusSeen = true
        pointerId = e.getPointerId(0)
        val page = placements.pick(e.x, e.y, view.height.toFloat())
        if (!gesture.down(action, page, boardReady = board != null)) return false
        if (gesture.state == GestureState.Drawing || gesture.state == GestureState.Erasing) {
            gesturePlacement = placements.placementOf(gesture.page)
            liveCount = 0
            erasing.clear()
            view.parent?.requestDisallowInterceptTouchEvent(true)
            point(e.x, e.y)
        }
        return true
    }

    private fun move(e: MotionEvent) {
        val index = e.findPointerIndex(pointerId)
        if (index < 0) return
        for (h in 0 until e.historySize) point(e.getHistoricalX(index, h), e.getHistoricalY(index, h))
        point(e.getX(index), e.getY(index))
    }

    private fun point(x: Float, y: Float) {
        val placement = placements.placementOf(gesture.page) ?: gesturePlacement ?: return
        val nx = placement.normX(x)
        val ny = placement.normY(y)
        if (gesture.state == GestureState.Erasing) {
            val board = board ?: return
            val radius = ERASER_DP * density / placement.width
            val hit = StrokeEraser.hit(board.strokes(gesture.page), nx, ny, radius, placement.aspect)
            if (hit.isNotEmpty() && erasing.addAll(hit.map { it.id })) pdfView?.invalidate()
            return
        }
        if (liveCount > 0) {
            val dx = nx - live[2 * (liveCount - 1)]
            val dy = (ny - live[2 * (liveCount - 1) + 1]) * placement.aspect
            if (dx * dx + dy * dy < MIN_STEP * MIN_STEP) return
        }
        if (2 * liveCount + 2 > live.size) live = live.copyOf(live.size * 2)
        live[2 * liveCount] = nx
        live[2 * liveCount + 1] = ny
        liveCount++
        pdfView?.invalidate()
    }

    private fun finish() {
        val state = gesture.state
        val outcome = gesture.up(points = liveCount, erased = erasing.size)
        if (outcome == GestureOutcome.Commit) commit(state)
        liveCount = 0
        erasing.clear()
        refresh()
    }

    /** The system took the touch: a stroke that was really drawn is kept, anything else dropped. */
    private fun cancel() {
        val state = gesture.state
        val outcome = gesture.cancel(points = liveCount)
        if (outcome == GestureOutcome.Commit) commit(state)
        liveCount = 0
        erasing.clear()
        refresh()
    }

    private fun commit(state: GestureState) {
        val board = board ?: return
        val page = gesture.page
        when (state) {
            GestureState.Drawing -> {
                val stroke = PenStroke(
                    id = UUID.randomUUID().toString(),
                    page = page,
                    color = mode.color,
                    width = mode.width.fraction,
                    points = live.copyOf(2 * liveCount),
                    createdAt = System.currentTimeMillis(),
                )
                val before = board.revision(page)
                persist(board.add(stroke))
                if (board.strokes(page).size > VECTOR_LIMIT) appendToBitmap(page, stroke, before, board.revision(page))
            }
            GestureState.Erasing -> persist(board.erase(erasing.toList()))
            else -> Unit
        }
    }

    private companion object {
        const val ERASER_DP = 14f
        const val MAX_CACHED_PATHS = 3000

        /** Above this many strokes on a page its ink is drawn from a bitmap. */
        const val VECTOR_LIMIT = 150
        const val MAX_BITMAPS = PenBitmapPlan.MAX_BITMAPS
        const val TAG = "PenInk"
        const val FLUSH_TIMEOUT_MS = 1_500L

        /** Points closer than this (page widths) add nothing to the line. */
        const val MIN_STEP = 0.0012f
    }
}

/** Catches the pen, the stylus and (until a stylus shows up) the finger; hands everything else to the PDF view below. */
internal class PenInputView(
    context: android.content.Context,
    private val controller: PdfPenController,
) : View(context) {
    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = controller.onTouch(this, event)
}
