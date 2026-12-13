package ru.kotovsk.iptvremote

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

class TuyaSettingsActivity : AccentActivity() {

    private val api = TuyaApi()

    private val regionCodes = arrayOf("eu", "cn", "us", "in")
    private val schemaCodes = arrayOf("smartlife", "tuyaSmart")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tuya_settings)

        val spRegion = findViewById<Spinner>(R.id.spRegion)
        val etClientId = findViewById<EditText>(R.id.etClientId)
        val etSecret = findViewById<EditText>(R.id.etClientSecret)
        val spSchema = findViewById<Spinner>(R.id.spSchema)
        val etLogin = findViewById<EditText>(R.id.etTuyaLogin)
        val etPassword = findViewById<EditText>(R.id.etTuyaPassword)
        val etCountry = findViewById<EditText>(R.id.etCountry)
        val tvResult = findViewById<TextView>(R.id.tvTuyaResult)

        val regionNames = arrayOf("Европа (Западная Европа, Россия)", "Китай", "США", "Индия")
        spRegion.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, regionNames)
        spRegion.setSelection(regionCodes.indexOf(Prefs.region).coerceAtLeast(0))

        val schemaNames = arrayOf("Smart Life", "Tuya Smart")
        spSchema.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, schemaNames)
        spSchema.setSelection(schemaCodes.indexOf(Prefs.schema).coerceAtLeast(0))

        etClientId.setText(Prefs.clientId)
        etSecret.setText(Prefs.clientSecret)
        etLogin.setText(Prefs.username)
        etPassword.setText(Prefs.password)
        etCountry.setText(Prefs.countryCode)

        fun saveAll() {
            Prefs.region = regionCodes[spRegion.selectedItemPosition]
            Prefs.clientId = etClientId.text.toString().trim()
            Prefs.clientSecret = etSecret.text.toString().trim()
            Prefs.schema = schemaCodes[spSchema.selectedItemPosition]
            Prefs.username = etLogin.text.toString().trim()
            Prefs.password = etPassword.text.toString()
            Prefs.countryCode = etCountry.text.toString().trim()
        }

        findViewById<Button>(R.id.btnTuyaCheck).setOnClickListener {
            saveAll()
            if (!Prefs.tuyaCredsFilled()) {
                Toast.makeText(this, getString(R.string.settings_need_creds), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            tvResult.text = getString(R.string.tuya_checking)
            lifecycleScope.launch {
                try {
                    api.ensureLogin()
                    val homes = api.homes()
                    val scenes = api.allScenes()
                    val socket = api.findSocket(api.devices())
                    tvResult.text = getString(
                        R.string.tuya_ok_fmt,
                        Prefs.uid,
                        homes.length(),
                        scenes.size,
                        if (socket != null) 1 else 0
                    )
                } catch (e: Exception) {
                    tvResult.text = getString(R.string.error_fmt, e.message ?: "")
                }
            }
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            saveAll()
            Toast.makeText(this, getString(R.string.settings_saved), Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
