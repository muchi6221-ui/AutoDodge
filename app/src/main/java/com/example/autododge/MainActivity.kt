package com.example.autododge

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        root.addView(TextView(this).apply {
            text = "AUTO DODGE\n\nЭкспериментальный автобот для 3 полос"
            textSize = 24f
            gravity = Gravity.CENTER
        }, match(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(TextView(this).apply {
            text = "Сначала разреши показ поверх других приложений. Для управления касаниями Android также попросит отдельно включить службу специальных возможностей."
            textSize = 16f
            setPadding(0, 24, 0, 24)
        })
        root.addView(button("1. Разрешить показ поверх окон") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        })
        root.addView(button("2. Открыть настройки специальных возможностей") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("3. Показать плавающее меню") {
            if (Settings.canDrawOverlays(this)) startService(Intent(this, OverlayService::class.java))
            else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(TextView(this).apply {
            text = "Автоуклонение экспериментальное: анализирует светлые ледяные препятствия на трёх полосах по образцу приложенного видео. Перед запуском проверь, что машина стоит в средней полосе. Распознавание может ошибаться; сначала тестируй на безопасном запуске."
            textSize = 13f
            setPadding(0, 24, 0, 0)
        })
        setContentView(root)
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { action() }
    }

    private fun match(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)
}
