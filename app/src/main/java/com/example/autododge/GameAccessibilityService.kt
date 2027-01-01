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
        val top = (h * .38f).toInt()
        val bottom = (h * .88f).toInt()
        val half = (w * .11f).toInt()
        val step = 3

        for (lane in 0..2) {
            val cx = centers[lane]
            val x0 = (cx - half).coerceAtLeast(0)
            val x1 = (cx + half).coerceAtMost(w - 1)
            val cols = ((x1 - x0) / step) + 1
            val rows = ((bottom - top) / step) + 1
            val white = Array(rows) { BooleanArray(cols) }
            var coloredHits = 0

            for (ry in 0 until rows) {
                val y = top + ry * step
                if (y >= bottom) continue
                for (rx in 0 until cols) {
                    val x = x0 + rx * step
                    if (x > x1) continue
                    val c = bitmap.getPixel(x, y)
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)

                    // Blue/cyan ice and strongly red vehicles.
                    val ice = b > 145 && g > 130 && b > r * 1.08f && b - r > 18
                    val redCar = r > 145 && r > g * 1.30f && r > b * 1.20f && g < 155
                    if (ice || redCar) coloredHits++

                    // Do not treat individual white snowflakes as obstacles.
                    // White objects count only when they form a sizeable connected shape.
                    white[ry][rx] = r > 205 && g > 205 && b > 205 &&
                        abs(r - g) < 32 && abs(g - b) < 32 && abs(r - b) < 32
                }
            }

            val seen = Array(rows) { BooleanArray(cols) }
            var largeWhiteObjects = 0
            for (ry in 0 until rows) {
                for (rx in 0 until cols) {
                    if (!white[ry][rx] || seen[ry][rx]) continue
                    val queue = ArrayDeque<Pair<Int, Int>>()
                    queue.add(ry to rx)
                    seen[ry][rx] = true
                    var area = 0
                    var minY = ry
                    var maxY = ry
                    var minX = rx
                    var maxX = rx
                    while (queue.isNotEmpty()) {
                        val (cy, cx2) = queue.removeFirst()
                        area++
                        minY = minOf(minY, cy)
                        maxY = maxOf(maxY, cy)
                        minX = minOf(minX, cx2)
                        maxX = maxOf(maxX, cx2)
                        val neighbors = arrayOf(
                            (cy - 1) to cx2, (cy + 1) to cx2,
                            cy to (cx2 - 1), cy to (cx2 + 1)
                        )
                        for ((ny, nx) in neighbors) {
                            if (ny in 0 until rows && nx in 0 until cols &&
                                white[ny][nx] && !seen[ny][nx]) {
                                seen[ny][nx] = true
                                queue.add(ny to nx)
                            }
                        }
                    }
                    if (area >= 12 && maxY - minY >= 3 && maxX - minX >= 2) {
                        largeWhiteObjects += area
                    }
                }
            }
            scores[lane] = maxOf(coloredHits, largeWhiteObjects / 3)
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