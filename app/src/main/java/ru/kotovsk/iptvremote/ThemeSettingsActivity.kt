package ru.kotovsk.iptvremote

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class ThemeSettingsActivity : AccentActivity() {

    private val accentKeys = arrayOf("purple", "blue", "teal", "green", "orange", "red")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_theme_settings)

        val rg = findViewById<RadioGroup>(R.id.rgTheme)
        when (Prefs.themeMode) {
            1 -> rg.check(R.id.rbLight)
            2 -> rg.check(R.id.rbDark)
            else -> rg.check(R.id.rbSystem)
        }
        rg.setOnCheckedChangeListener { _, id ->
            Prefs.themeMode = when (id) {
                R.id.rbLight -> 1
                R.id.rbDark -> 2
                else -> 0
            }
            (application as App).applyTheme()
        }

        buildAccentRow()

        findViewById<Button>(R.id.btnDone).setOnClickListener { finish() }
    }

    private fun buildAccentRow() {
        val row = findViewById<LinearLayout>(R.id.llAccents)
        row.removeAllViews()
        val density = resources.displayMetrics.density
        val size = (48 * density).toInt()
        val margin = (14 * density).toInt()

        val ringColor = TypedValue().also {
            theme.resolveAttribute(android.R.attr.textColorPrimary, it, true)
        }.data

        val names = resources.getStringArray(R.array.accent_names)
        for (i in accentKeys.indices) {
            val v = View(this)
            v.layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = margin }
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                val resId = resources.getIdentifier("accent_${accentKeys[i]}", "color", packageName)
                setColor(ContextCompat.getColor(this@ThemeSettingsActivity, resId))
                if (i == Prefs.accent) setStroke((4 * density).toInt(), ringColor)
            }
            v.background = bg
            v.contentDescription = names[i]
            v.setOnClickListener {
                Prefs.accent = i
                recreate()
            }
            row.addView(v)
        }
    }
}
