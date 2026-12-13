package ru.kotovsk.iptvremote

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/** Применяет выбранную акцентную тему ко всем экранам приложения */
open class AccentActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(this)
        super.onCreate(savedInstanceState)
        // оверлей применяется до setContentView в наследниках
        val styles = resources.obtainTypedArray(R.array.accent_styles)
        val idx = Prefs.accent.coerceIn(0, styles.length() - 1)
        theme.applyStyle(styles.getResourceId(idx, R.style.ThemeOverlay_IPTVRemote), true)
        styles.recycle()
    }
}
