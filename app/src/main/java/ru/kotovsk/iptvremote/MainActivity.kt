package ru.kotovsk.iptvremote

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch
import org.json.JSONObject

class MainActivity : AccentActivity() {

    private var player: ExoPlayer? = null
    private var playerUrl: String? = null
    private lateinit var api: TuyaApi

    private var socket: JSONObject? = null          // расширенный режим
    private var simpleSocket: SimpleDevice? = null  // простой режим
    private var simpleScenes: List<SceneRow> = emptyList()

    private val simpleMode: Boolean get() = Prefs.smToken.isNotEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        api = TuyaApi()
        setContentView(R.layout.activity_main)

        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.btnSocket).setOnClickListener { onSocketClicked() }
    }

    private fun setupPlayer() {
        player?.release()
        val p = ExoPlayer.Builder(this).build()
        player = p
        findViewById<PlayerView>(R.id.playerView).player = p
        p.setMediaItem(MediaItem.fromUri(Prefs.videoUrl))
        p.prepare()
        p.playWhenReady = Prefs.autoStart
        playerUrl = Prefs.videoUrl
    }

    override fun onResume() {
        super.onResume()
        if (player == null || playerUrl != Prefs.videoUrl) {
            setupPlayer()
        }
        refreshSocketState()
    }

    override fun onPause() {
        super.onPause()
        player?.playWhenReady = false
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }

    private fun setStatus(text: String) {
        findViewById<TextView>(R.id.tvSocketStatus)?.text = text
    }

    private fun refreshSocketState() {
        if (simpleMode) {
            lifecycleScope.launch {
                try {
                    val devices = SimpleTuya.discoverFresh().first
                    val dev = SimpleTuya.findSocket(devices)
                    simpleSocket = dev
                    simpleScenes = SimpleTuya.sceneRows(devices)
                    if (dev == null) {
                        setStatus(getString(R.string.socket_not_found))
                    } else {
                        val state = if (dev.state == true) getString(R.string.socket_on) else getString(R.string.socket_off)
                        setStatus(getString(R.string.socket_status_fmt, dev.name, state))
                    }
                } catch (e: Exception) {
                    setStatus(getString(R.string.socket_status_unknown))
                }
            }
            return
        }
        if (!Prefs.tuyaCredsFilled()) return
        lifecycleScope.launch {
            try {
                api.ensureLogin()
                val dev = api.findSocket(api.devices())
                socket = dev
                if (dev == null) {
                    setStatus(getString(R.string.socket_not_found))
                } else {
                    val state = if (api.socketOn(dev)) getString(R.string.socket_on) else getString(R.string.socket_off)
                    setStatus(getString(R.string.socket_status_fmt, dev.optString("name"), state))
                }
            } catch (e: Exception) {
                setStatus(getString(R.string.socket_status_unknown))
            }
        }
    }

    private fun onSocketClicked() {
        val btn = findViewById<Button>(R.id.btnSocket)
        btn.isEnabled = false
        lifecycleScope.launch {
            try {
                if (simpleMode) {
                    val devices = SimpleTuya.discoverFresh().first
                    simpleSocket = SimpleTuya.findSocket(devices)
                    simpleScenes = SimpleTuya.sceneRows(devices)
                    showSheet(simpleScenes)
                } else {
                    api.ensureLogin()
                    val scenes = api.allScenes()
                    if (socket == null) {
                        socket = api.findSocket(api.devices())
                    }
                    showSheet(scenes)
                }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
            } finally {
                btn.isEnabled = true
            }
        }
    }

    private fun showSheet(scenes: List<SceneRow>) {
        val dlg = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_socket, null)
        dlg.setContentView(view)

        val rv = view.findViewById<RecyclerView>(R.id.rvScenes)
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = SceneAdapter(scenes) { row ->
            lifecycleScope.launch {
                try {
                    if (simpleMode) {
                        SimpleTuya.control(row.sceneId, true)
                    } else {
                        api.triggerScene(row.homeId, row.sceneId)
                    }
                    Toast.makeText(this@MainActivity, getString(R.string.scene_started_fmt, row.name), Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }

        val tvName = view.findViewById<TextView>(R.id.tvSocketName)
        val sw = view.findViewById<SwitchMaterial>(R.id.swSocket)

        if (simpleMode) {
            val dev = simpleSocket
            if (dev != null) {
                tvName.text = dev.name
                sw.isEnabled = true
                sw.isChecked = dev.state == true
                sw.setOnCheckedChangeListener { _, checked ->
                    val d = simpleSocket ?: return@setOnCheckedChangeListener
                    lifecycleScope.launch {
                        try {
                            SimpleTuya.control(d.id, checked)
                            simpleSocket = d.copy(state = checked)
                            val state = if (checked) getString(R.string.socket_on) else getString(R.string.socket_off)
                            setStatus(getString(R.string.socket_status_fmt, d.name, state))
                        } catch (e: Exception) {
                            sw.isChecked = !checked
                            Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } else {
                tvName.text = getString(R.string.socket_not_found)
                sw.isEnabled = false
            }
        } else {
            val dev = socket
            if (dev != null) {
                val code = api.socketCode(dev)
                tvName.text = dev.optString("name")
                sw.isEnabled = true
                sw.isChecked = api.socketOn(dev)
                sw.setOnCheckedChangeListener { _, checked ->
                    val d = socket ?: return@setOnCheckedChangeListener
                    lifecycleScope.launch {
                        try {
                            api.setSocket(d.optString("id"), code, checked)
                        } catch (e: Exception) {
                            sw.isChecked = !checked
                            Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
                        }
                    }
                }
            } else {
                tvName.text = getString(R.string.socket_not_found)
                sw.isEnabled = false
            }
        }
        dlg.show()
    }
}

class SceneAdapter(
    private val items: List<SceneRow>,
    private val onRun: (SceneRow) -> Unit
) : RecyclerView.Adapter<SceneAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.tvSceneName)
        val btn: Button = v.findViewById(R.id.btnRunScene)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = android.view.LayoutInflater.from(parent.context).inflate(R.layout.item_scene, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val row = items[position]
        holder.name.text = row.name
        holder.btn.setOnClickListener { onRun(row) }
    }
}
