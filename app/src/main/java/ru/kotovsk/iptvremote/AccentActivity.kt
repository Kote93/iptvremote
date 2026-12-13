package ru.kotovsk.iptvremote

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat

/** Применяет выбранную акцентную тему ко всем экранам приложения */
open class AccentActivity : AppCompatActivity() {

    private var appliedAccent: Int = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(this)
        super.onCreate(savedInstanceState)
        // оверлей применяется до setContentView в наследниках
        val styles = resources.obtainTypedArray(R.array.accent_styles)
        val idx = Prefs.accent.coerceIn(0, styles.length() - 1)
        theme.applyStyle(styles.getResourceId(idx, R.style.ThemeOverlay_IPTVRemote), true)
        styles.recycle()
        appliedAccent = Prefs.accent

        // прозрачные системные бары: акцентная полоса сверху исчезает
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        val lightIcons = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_NO
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.isAppearanceLightStatusBars = lightIcons
        c.isAppearanceLightNavigationBars = lightIcons
    }

    override fun onResume() {
        super.onResume()
        // акцент сменили в настройках, пока экран был в фоне — пересоздаём с новым цветом
        if (appliedAccent != Prefs.accent) recreate()
    }
}
