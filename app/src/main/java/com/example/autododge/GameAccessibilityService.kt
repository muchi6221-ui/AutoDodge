package com.example.autododge

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs

/** Experimental three-lane vision controller. */
class GameAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var autoRunning = false
    @Volatile private var diagnostic = "Ожидание запуска"
    private var currentLane = 1
    private var lastMoveAt = 0L
    private var screenshotBusy = false

    private val scan: Runnable = object : Runnable {
        override fun run() {
            if (!autoRunning || Build.VERSION.SDK_INT < 30 || screenshotBusy) return
            screenshotBusy = true
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val buffer = result.hardwareBuffer
                            try {
                                val hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                if (hardwareBitmap != null) {
                                    // Accessibility screenshots arrive as HARDWARE bitmaps.
                                    // getPixel() is unsupported on them, so copy to software first.
                                    val softwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                    if (softwareBitmap != null) {
                                        try {
                                            val obstacles = detectObstacles(softwareBitmap)
                                            diagnostic = "Экран ${softwareBitmap.width}×${softwareBitmap.height}; полосы: ${obstacles.joinToString(",")}; полоса авто: ${currentLane + 1}"
                                            chooseLane(obstacles)
                                        } finally {
                                            softwareBitmap.recycle()
                                        }
                                    } else {
                                        diagnostic = "Ошибка: не удалось преобразовать снимок в обычный Bitmap"
                                    }
                                    hardwareBitmap.recycle()
                                } else {
                                    diagnostic = "Ошибка: снимок пустой"
                                }
                            } finally {
                                buffer.close()
                            }
                        } catch (e: Exception) { diagnostic = "Ошибка обработки снимка: ${e.message}" }
                        screenshotBusy = false
                        if (autoRunning) handler.postDelayed(scan, 400)
                    }
                    override fun onFailure(errorCode: Int) {
                        diagnostic = if (errorCode == 3) "Слишком частые снимки; повтор через 600 мс" else "Не удалось снять экран, код $errorCode"
                        screenshotBusy = false
                        if (autoRunning) handler.postDelayed(scan, 600)
                    }
                }
            )
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { }
    override fun onInterrupt() { stopAuto() }

    fun startAuto(): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        autoRunning = true
        diagnostic = "Запущено: ожидаю снимок экрана…"
        currentLane = 1
        lastMoveAt = 0L
        handler.removeCallbacks(scan)
        handler.post(scan)
        return true
    }

    fun stopAuto() {
        autoRunning = false
        handler.removeCallbacks(scan)
    }

    fun isAutoRunning() = autoRunning
    fun diagnosticStatus() = diagnostic

    private fun detectObstacles(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        val centers = intArrayOf((w * .22f).toInt(), (w * .50f).toInt(), (w * .78f).toInt())
        val scores = IntArray(3)

        // Only inspect the approach area immediately in front of the player's car.
        // Narrow lane windows exclude the dashed lane dividers and roadside scenery.
        val top = (h * .52f).toInt()
        val bottom = (h * .82f).toInt()
        val half = (w * .085f).toInt()
        val step = 3

        fun countObjects(mask: Array<BooleanArray>, minArea: Int): Int {
            val rows = mask.size
            if (rows == 0) return 0
            val cols = mask[0].size
            val seen = Array(rows) { BooleanArray(cols) }
            var count = 0
            for (sy in 0 until rows) {
                for (sx in 0 until cols) {
                    if (!mask[sy][sx] || seen[sy][sx]) continue
                    val queue = ArrayDeque<Pair<Int, Int>>()
                    queue.add(sy to sx)
                    seen[sy][sx] = true
                    var area = 0
                    var minY = sy
                    var maxY = sy
                    var minX = sx
                    var maxX = sx
                    while (queue.isNotEmpty()) {
                        val (cy, cx) = queue.removeFirst()
                        area++
                        minY = minOf(minY, cy)
                        maxY = maxOf(maxY, cy)
                        minX = minOf(minX, cx)
                        maxX = maxOf(maxX, cx)
                        for (dy in -1..1) {
                            for (dx in -1..1) {
                                if (dy == 0 && dx == 0) continue
                                val ny = cy + dy
                                val nx = cx + dx
                                if (ny in 0 until rows && nx in 0 until cols &&
                                    mask[ny][nx] && !seen[ny][nx]) {
                                    seen[ny][nx] = true
                                    queue.add(ny to nx)
                                }
                            }
                        }
                    }
                    if (area >= minArea && maxY - minY >= 2 && maxX - minX >= 2) count++
                }
            }
            return count
        }

        for (lane in 0..2) {
            val cx = centers[lane]
            val x0 = (cx - half).coerceAtLeast(0)
            val x1 = (cx + half).coerceAtMost(w - 1)
            val cols = ((x1 - x0) / step) + 1
            val rows = ((bottom - top) / step) + 1
            val ice = Array(rows) { BooleanArray(cols) }
            val red = Array(rows) { BooleanArray(cols) }
            val white = Array(rows) { BooleanArray(cols) }

            for (ry in 0 until rows) {
                val y = top + ry * step
                if (y >= bottom) continue
                for (rx in 0 until cols) {
                    val x = x0 + rx * step
                    if (x > x1) continue
                    val color = bitmap.getPixel(x, y)
                    val r = Color.red(color)
                    val g = Color.green(color)
                    val b = Color.blue(color)

                    ice[ry][rx] = b > 145 && g > 130 && b > r * 1.08f && b - r > 18
                    red[ry][rx] = r > 145 && r > g * 1.30f && r > b * 1.20f && g < 155
                    white[ry][rx] = r > 205 && g > 205 && b > 205 &&
                        abs(r - g) < 32 && abs(g - b) < 32 && abs(r - b) < 32
                }
            }

            // Count connected objects, not raw colored pixels. Isolated snowflakes
            // and thin road markings therefore do not fill an entire lane score.
            val objectCount = countObjects(ice, 8) +
                countObjects(red, 8) +
                countObjects(white, 12)
            scores[lane] = objectCount * 10
        }
        return scores
    }

    private fun chooseLane(scores: IntArray) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastMoveAt < 700) return
        val threshold = 5
        if (scores[currentLane] < threshold) { diagnostic += "; препятствие не найдено"; return }
        val candidates = (0..2).filter { it != currentLane && scores[it] < threshold }
        if (candidates.isEmpty()) { diagnostic += "; свободной полосы нет"; return }
        val target = candidates.minWithOrNull(
            compareBy<Int> { scores[it] }.thenBy { abs(it - currentLane) }
        ) ?: return
        val moved = if (target < currentLane) swipeLeft() else swipeRight()
        diagnostic += if (moved) "; свайп в ${target + 1}-ю полосу отправлен" else "; свайп не отправлен"
        if (moved) {
            currentLane = target
            lastMoveAt = now
        }
    }

    fun swipeLeft(): Boolean = swipe(0.72f, 0.72f, 0.28f, 0.72f)
    fun swipeRight(): Boolean = swipe(0.28f, 0.72f, 0.72f, 0.72f)

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(dm.widthPixels * x1, dm.heightPixels * y1)
            lineTo(dm.widthPixels * x2, dm.heightPixels * y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 160))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    override fun onDestroy() {
        stopAuto()
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: GameAccessibilityService? = null
            private set
    }
}