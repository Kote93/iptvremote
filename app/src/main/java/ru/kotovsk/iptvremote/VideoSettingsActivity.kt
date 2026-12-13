package ru.kotovsk.iptvremote

import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial

class VideoSettingsActivity : AccentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_video_settings)

        val etUrl = findViewById<EditText>(R.id.etVideoUrl)
        val swAuto = findViewById<SwitchMaterial>(R.id.swAutoStart)
        etUrl.setText(Prefs.videoUrl)
        swAuto.isChecked = Prefs.autoStart

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            Prefs.videoUrl = etUrl.text.toString().trim()
            Prefs.autoStart = swAuto.isChecked
            Toast.makeText(this, getString(R.string.settings_saved), Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
