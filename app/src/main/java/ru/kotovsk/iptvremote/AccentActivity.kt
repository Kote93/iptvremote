package ru.kotovsk.iptvremote

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Применяет выбранную акцентную тему ко всем экранам приложения */
open class AccentActivity : AppCompatActivity() {

    companion object {
        /** Какой акцентный оверлей применён последним (для отлова смены в настройках) */
        var appliedAccent: Int = -1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(this)
        super.onCreate(savedInstanceState)
        // оверлей применяется до setContentView в наследниках
        val styles = resources.obtainTypedArray(R.array.accent_styles)
        val idx = Prefs.accent.coerceIn(0, styles.length() - 1)
        theme.applyStyle(styles.getResourceId(idx, R.style.ThemeOverlay_IPTVRemote), true)
        styles.recycle()
        appliedAccent = Prefs.accent
    }

    override fun onResume() {
        super.onResume()
        // акцент сменили в настройках, пока экран был в фоне — пересоздаём с новым цветом
        if (appliedAccent != Prefs.accent) recreate()
    }
}
