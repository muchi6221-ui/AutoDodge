package com.example.autododge

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var panel: LinearLayout? = null
    private var controls: LinearLayout? = null
    private var status: TextView? = null
    private var collapsed = false
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshTask = object : Runnable { override fun run() { refreshStatus(); uiHandler.postDelayed(this, 500) } }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(10, 8, 10, 8)
            setBackgroundColor(0xEE20242B.toInt())
        }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val header = TextView(this).apply {
            text = "AUTO DODGE  •  EXPERIMENTAL"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            setPadding(4, 8, 12, 8)
        }
        headerRow.addView(header, LinearLayout.LayoutParams(0, -2, 1f))
        headerRow.addView(Button(this).apply {
            text = "—"
            contentDescription = "Свернуть меню"
            setOnClickListener { toggleCollapsed() }
        })
        layout.addView(headerRow)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        controls = body
        status = TextView(this).apply {
            text = serviceStatus()
            setTextColor(0xFFDDDDDD.toInt())
            textSize = 12f
            setPadding(4, 0, 4, 8)
        }
        body.addView(status)
        body.addView(actionButton("▶ Запустить автоуклонение") {
            val ok = GameAccessibilityService.instance?.startAuto() == true
            status?.text = if (ok) "Автоуклонение включено. Экспериментальный режим." else "Служба недоступна или Android ниже 11. Проверь специальные возможности."
        })
        body.addView(actionButton("■ Остановить автоуклонение") {
            GameAccessibilityService.instance?.stopAuto()
            refreshStatus()
        })
        body.addView(actionButton("Тест: свайп влево") { GameAccessibilityService.instance?.swipeLeft(); refreshStatus() })
        body.addView(actionButton("Тест: свайп вправо") { GameAccessibilityService.instance?.swipeRight(); refreshStatus() })
        body.addView(actionButton("Закрыть меню") { stopSelf() })
        layout.addView(body)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 16; y = 120 }
        header.setOnTouchListener(object : android.view.View.OnTouchListener {
            var startX = 0; var startY = 0; var touchX = 0f; var touchY = 0f
            override fun onTouch(v: android.view.View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> { startX = params.x; startY = params.y; touchX = event.rawX; touchY = event.rawY; return true }
                    MotionEvent.ACTION_MOVE -> { params.x = startX - (event.rawX - touchX).toInt(); params.y = startY + (event.rawY - touchY).toInt(); wm.updateViewLayout(layout, params); return true }
                    MotionEvent.ACTION_UP -> return true
                }
                return false
            }
        })
        wm.addView(layout, params)
        panel = layout
        uiHandler.post(refreshTask)
    }

    private fun toggleCollapsed() {
        collapsed = !collapsed
        controls?.visibility = if (collapsed) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun serviceStatus() = if (GameAccessibilityService.instance != null)
        if (GameAccessibilityService.instance?.isAutoRunning() == true) "Автоуклонение включено (эксперимент)." else "Служба управления подключена. Нажми запуск автоуклонения."
    else "Включи AUTO DODGE в настройках специальных возможностей Android."

    private fun refreshStatus() {
        val svc = GameAccessibilityService.instance
        status?.text = if (svc?.isAutoRunning() == true) svc.diagnosticStatus() else serviceStatus()
    }
    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(refreshTask)
        panel?.let { wm.removeView(it) }
        panel = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
