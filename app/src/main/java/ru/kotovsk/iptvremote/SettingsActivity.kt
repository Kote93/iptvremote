package ru.kotovsk.iptvremote

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AccentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        // версия и дата сборки — из BuildConfig, заполняется на этапе компиляции
        findViewById<TextView>(R.id.tvBuildInfo).text =
            getString(R.string.build_info_fmt, BuildConfig.VERSION_NAME, BuildConfig.BUILD_DATE)

        findViewById<View>(R.id.rowVideo).setOnClickListener {
            startActivity(Intent(this, VideoSettingsActivity::class.java))
        }
        findViewById<View>(R.id.rowTheme).setOnClickListener {
            startActivity(Intent(this, ThemeSettingsActivity::class.java))
        }
        findViewById<View>(R.id.rowTuya).setOnClickListener {
            startActivity(Intent(this, TuyaSettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        val tv = findViewById<TextView>(R.id.tvTuyaSubtitle) ?: return
        tv.text = when {
            Prefs.smToken.isNotEmpty() -> getString(R.string.tuya_connected_fmt,
                Prefs.username.ifBlank { "…" }.take(12) + if (Prefs.username.length > 12) "…" else "")
            !Prefs.tuyaCredsFilled() -> getString(R.string.tuya_not_set)
            Prefs.accessToken.isNullOrEmpty() -> getString(R.string.tuya_filled_not_checked)
            else -> getString(R.string.tuya_connected_fmt,
                Prefs.uid.ifBlank { "…" }.take(12) + if (Prefs.uid.length > 12) "…" else "")
        }
    }
}
