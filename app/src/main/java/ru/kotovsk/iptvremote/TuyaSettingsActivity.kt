package ru.kotovsk.iptvremote

import android.os.Bundle
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import androidx.appcompat.app.AlertDialog
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class TuyaSettingsActivity : AccentActivity() {

    private val simple = SimpleTuya
    private val api = TuyaApi()

    private val regionCodes = arrayOf("eu", "cn", "us", "in")
    private val schemaCodes = arrayOf("smartlife", "tuyaSmart")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tuya_settings)

        val spRegion = findViewById<Spinner>(R.id.spRegion)
        val etLogin = findViewById<EditText>(R.id.etTuyaLogin)
        val etPassword = findViewById<EditText>(R.id.etTuyaPassword)
        val etCountry = findViewById<EditText>(R.id.etCountry)
        val etClientId = findViewById<EditText>(R.id.etClientId)
        val etSecret = findViewById<EditText>(R.id.etClientSecret)
        val spSchema = findViewById<Spinner>(R.id.spSchema)
        val tvSimpleResult = findViewById<TextView>(R.id.tvSimpleResult)
        val tvResult = findViewById<TextView>(R.id.tvTuyaResult)

        val regionNames = arrayOf("Европа (Западная Европа, Россия)", "Китай", "США", "Индия")
        spRegion.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, regionNames)
        spRegion.setSelection(regionCodes.indexOf(Prefs.region).coerceAtLeast(0))

        val schemaNames = arrayOf("Smart Life", "Tuya Smart")
        spSchema.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, schemaNames)
        spSchema.setSelection(schemaCodes.indexOf(Prefs.schema).coerceAtLeast(0))

        etCountry.setText(Prefs.countryCode)
        etClientId.setText(Prefs.clientId)
        etSecret.setText(Prefs.clientSecret)

        fun saveAll() {
            Prefs.region = regionCodes[spRegion.selectedItemPosition]
            // пустые поля не затирают сохранённые данные
            val login = etLogin.text.toString().trim()
            if (login.isNotEmpty()) Prefs.username = login
            val pass = etPassword.text.toString()
            if (pass.isNotEmpty()) Prefs.password = pass
            Prefs.countryCode = etCountry.text.toString().trim()
            Prefs.clientId = etClientId.text.toString().trim()
            Prefs.clientSecret = etSecret.text.toString().trim()
            Prefs.schema = schemaCodes[spSchema.selectedItemPosition]
        }

        // ---------- Простой режим: только логин и пароль ----------
        findViewById<Button>(R.id.btnSimpleCheck).setOnClickListener {
            saveAll()
            if (Prefs.username.isBlank() || Prefs.password.isBlank()) {
                Toast.makeText(this, getString(R.string.settings_need_creds), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            tvSimpleResult.text = getString(R.string.tuya_simple_checking)
            lifecycleScope.launch {
                try {
                    simple.login()
                    val devices = simple.discoverFresh().first
                    val sockets = mutableListOf<SimpleDevice>()
                    for (i in 0 until devices.length()) {
                        val d = SimpleTuya.mapDevice(devices.getJSONObject(i))
                        if (d.id.isNotBlank() && d.devType == "switch") sockets.add(d)
                    }
                    val socket = when {
                        sockets.isEmpty() -> null
                        sockets.size == 1 -> { Prefs.smSocketId = sockets[0].id; sockets[0] }
                        else -> {
                            val saved = Prefs.smSocketId
                            sockets.firstOrNull { it.id == saved }
                                ?: suspendCancellableCoroutine<SimpleDevice> { cont ->
                                    val names = sockets.map { "${it.name} (${it.id.takeLast(6)})" }.toTypedArray()
                                    AlertDialog.Builder(this@TuyaSettingsActivity)
                                        .setTitle(R.string.socket_choose_title)
                                        .setItems(names) { _, which ->
                                            Prefs.smSocketId = sockets[which].id
                                            cont.resume(sockets[which])
                                        }
                                        .setCancelable(false)
                                        .show()
                                }
                        }
                    }
                    val scenes = simple.sceneRows(devices)
                    tvSimpleResult.text = if (socket == null) {
                        getString(R.string.tuya_simple_no_socket)
                    } else {
                        val state = if (socket.state == true) getString(R.string.socket_on) else getString(R.string.socket_off)
                        getString(R.string.tuya_simple_ok_fmt, socket.name, state, scenes.size)
                    }
                } catch (e: Exception) {
                    tvSimpleResult.text = getString(R.string.error_fmt, e.message ?: "")
                }
            }
        }

        // ---------- Расширенный режим: ключи Tuya ----------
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
