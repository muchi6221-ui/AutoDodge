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
                            val bitmap = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                            if (bitmap != null) {
                                val obstacles = detectObstacles(bitmap)
                                bitmap.recycle()
                                chooseLane(obstacles)
                            }
                            buffer.close()
                        } catch (_: Exception) { }
                        screenshotBusy = false
                        if (autoRunning) handler.postDelayed(scan, 220)
                    }
                    override fun onFailure(errorCode: Int) {
                        screenshotBusy = false
                        if (autoRunning) handler.postDelayed(scan, 450)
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

    private fun detectObstacles(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        // Three lane centers in the gameplay view.
        val centers = intArrayOf((w * .315f).toInt(), (w * .50f).toInt(), (w * .685f).toInt())
        val scores = IntArray(3)
        val top = (h * .34f).toInt()
        val bottom = (h * .72f).toInt()
        val half = (w * .065f).toInt()
        for (lane in 0..2) {
            val cx = centers[lane]
            val x0 = (cx - half).coerceAtLeast(0)
            val x1 = (cx + half).coerceAtMost(w - 1)
            var hits = 0
            var whiteObjectHits = 0
            for (y in top until bottom step 3) {
                for (x in x0..x1 step 3) {
                    val c = bitmap.getPixel(x, y)
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    val ice = b > 145 && g > 130 && b > r * 1.08f && b - r > 18
                    val redCar = r > 145 && r > g * 1.30f && r > b * 1.20f && g < 155
                    // White vehicles and snowmen: count neutral bright pixels separately
                    // so small white road markings do not trigger avoidance by themselves.
                    val brightWhite = r > 205 && g > 205 && b > 205 &&
                        abs(r - g) < 32 && abs(g - b) < 32 && abs(r - b) < 32
                    if (ice || redCar) hits++
                    if (brightWhite) whiteObjectHits++
                }
            }
            scores[lane] = maxOf(hits, whiteObjectHits / 3)
        }
        return scores
    }

    private fun chooseLane(scores: IntArray) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastMoveAt < 700) return
        // Lower threshold makes smaller/distant obstacles trigger an early lane change.
        val threshold = 8
        if (scores[currentLane] < threshold) return
        val candidates = (0..2).filter { it != currentLane && scores[it] < threshold }
        if (candidates.isEmpty()) return
        val target = candidates.minWithOrNull(
            compareBy<Int> { scores[it] }.thenBy { abs(it - currentLane) }
        ) ?: return
        val moved = if (target < currentLane) swipeLeft() else swipeRight()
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
