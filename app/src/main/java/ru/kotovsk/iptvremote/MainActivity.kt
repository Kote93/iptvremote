package ru.kotovsk.iptvremote

import android.content.Intent
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.view.View
import android.view.TextureView
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerControlView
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
    private var retryCount = 0
    private var retryScheduled = false
    private var lastState = Player.STATE_IDLE
    private lateinit var api: TuyaApi

    private var socket: JSONObject? = null          // расширенный режим
    private var simpleSocket: SimpleDevice? = null  // простой режим
    private var simpleScenes: List<SceneRow> = emptyList()

    private var textureView: TextureView? = null
    private val blurHandler = Handler(Looper.getMainLooper())
    private var blurRunnable: Runnable? = null

    private val simpleMode: Boolean get() = Prefs.smToken.isNotEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        api = TuyaApi()
        setContentView(R.layout.activity_main)

        // Кадр 16:9 по центру, строка контролов — отдельным блоком под видео
        val pv = findViewById<PlayerView>(R.id.playerView)
        pv.layoutParams = pv.layoutParams.apply {
            height = resources.displayMetrics.widthPixels * 9 / 16
        }
        val pc = findViewById<PlayerControlView>(R.id.playerControlView)
        pc.setShowTimeoutMs(0)   // контролы под кадром не скрываются
        pc.show()

        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<TextView>(R.id.btnSocket).setOnClickListener { onSocketClicked() }
        findViewById<ImageButton>(R.id.btnPlay).setOnClickListener { runQuickScene(false) }
        findViewById<ImageButton>(R.id.btnStop).setOnClickListener { runQuickScene(true) }
        setupBlurUnderlay()
        findViewById<ImageButton>(R.id.btnRefresh).setOnClickListener {
            Toast.makeText(this, getString(R.string.toast_stream_refreshed), Toast.LENGTH_SHORT).show()
            setupPlayer()
        }
    }

    private fun setupPlayer() {
        player?.release()
        val p = ExoPlayer.Builder(this).build()
        player = p
        findViewById<PlayerView>(R.id.playerView).player = p
        findViewById<PlayerControlView>(R.id.playerControlView).player = p
        retryCount = 0
        retryScheduled = false
        lastState = Player.STATE_IDLE
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val prev = lastState
                lastState = playbackState
                if (playbackState == Player.STATE_READY) retryCount = 0
                // плеер встал после успешного старта — переподключаемся
                if (prev == Player.STATE_READY && playbackState == Player.STATE_IDLE && !retryScheduled) {
                    scheduleRetry()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!retryScheduled) scheduleRetry()
            }
        })
        p.setMediaItem(MediaItem.fromUri(Prefs.videoUrl))
        p.prepare()
        p.playWhenReady = Prefs.autoStart
        playerUrl = Prefs.videoUrl
    }

    private fun scheduleRetry() {
        val p = player ?: return
        retryScheduled = true
        retryCount++
        // несколько быстрых попыток, дальше — раз в 10 секунд; максимум 10 попыток
        val delay = if (retryCount <= 2) 2000L else 10000L
        Handler(Looper.getMainLooper()).postDelayed({
            retryScheduled = false
            if (player !== p) return@postDelayed
            p.setMediaItem(MediaItem.fromUri(Prefs.videoUrl))
            p.prepare()
            p.playWhenReady = true
        }, delay)
    }

    override fun onResume() {
        super.onResume()
        if (player == null || playerUrl != Prefs.videoUrl) {
            setupPlayer()
        }
        refreshSocketState()
        startBlurLoop()
    }

    override fun onPause() {
        super.onPause()
        player?.playWhenReady = false
        blurRunnable?.let { blurHandler.removeCallbacks(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
        blurRunnable?.let { blurHandler.removeCallbacks(it) }
    }

    private fun setStatus(text: String) {
        findViewById<TextView>(R.id.tvSocketStatus)?.text = text
    }

    private fun refreshSocketState() {
        if (simpleMode) {
            lifecycleScope.launch {
                try {
                    val devices = SimpleTuya.discoverFresh().first
                    val dev = SimpleTuya.findSocket(devices, Prefs.smSocketId)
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
        val btn = findViewById<TextView>(R.id.btnSocket)
        btn.isEnabled = false
        lifecycleScope.launch {
            try {
                if (simpleMode) {
                    val devices = SimpleTuya.discoverFresh().first
                    simpleSocket = SimpleTuya.findSocket(devices, Prefs.smSocketId)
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

    /** Найти TextureView в дереве PlayerView (нужен для снимков кадра под стекло) */
    private fun findTextureView(v: View): TextureView? {
        if (v is TextureView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findTextureView(v.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    /** Подложка под панель: скруглённая маска + блюр кадра (API 31+) */
    private fun setupBlurUnderlay() {
        val iv = findViewById<ImageView>(R.id.blurBg)
        val radius = 28f * resources.displayMetrics.density
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        iv.clipToOutline = true
        if (Build.VERSION.SDK_INT >= 31) {
            iv.setRenderEffect(RenderEffect.createBlurEffect(26f, 26f, Shader.TileMode.CLAMP))
        }
    }

    /** Периодически снимать кадр с TextureView в стеклянную подложку */
    private fun startBlurLoop() {
        blurRunnable?.let { blurHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) return
                val iv = findViewById<ImageView>(R.id.blurBg)
                val tv = textureView ?: findTextureView(findViewById<View>(R.id.playerView))
                textureView = tv
                if (tv != null && iv != null && tv.width > 0 && tv.height > 0) {
                    try {
                        val bmp = tv.getBitmap(tv.width / 8, tv.height / 8)
                        if (bmp != null) iv.setImageBitmap(bmp)
                    } catch (e: Exception) {
                        // кадр пока недоступен — просто пропускаем
                    }
                }
                blurHandler.postDelayed(this, 1000)
            }
        }
        blurRunnable = r
        blurHandler.postDelayed(r, 700)
    }

    /** Найти сценарий эфира: Плей — запуск, Стоп — завершение */
    private fun findScene(scenes: List<SceneRow>, stop: Boolean): SceneRow? {
        return scenes.firstOrNull { row ->
            val n = row.name.lowercase()
            if (stop) n.contains("эфир") && (n.contains("заверш") || n.contains("конец") || n.contains("стоп"))
            else n.contains("эфир") && n.contains("запуск")
        } ?: scenes.firstOrNull { row ->
            val n = row.name.lowercase()
            if (stop) n.contains("заверш") || n.contains("стоп") || n.contains("выключ")
            else n.contains("запуск")
        }
    }

    /** Быстрый запуск эфира с нижней панели */
    private fun runQuickScene(stop: Boolean) {
        val btn = findViewById<ImageButton>(if (stop) R.id.btnStop else R.id.btnPlay)
        btn.isEnabled = false
        lifecycleScope.launch {
            try {
                val scenes = if (simpleMode) {
                    val devices = SimpleTuya.discoverFresh().first
                    simpleScenes = SimpleTuya.sceneRows(devices)
                    simpleScenes
                } else {
                    api.ensureLogin()
                    api.allScenes()
                }
                val row = findScene(scenes, stop)
                if (row == null) {
                    Toast.makeText(this@MainActivity, getString(R.string.scene_not_found), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (simpleMode) {
                    SimpleTuya.control(row.sceneId, true)
                } else {
                    api.triggerScene(row.homeId, row.sceneId)
                }
                Toast.makeText(this@MainActivity, getString(R.string.scene_started_fmt, row.name), Toast.LENGTH_SHORT).show()
                sceneEffectOn(row.name)?.let { on -> updateSocketVisual(on) }
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
            } finally {
                btn.isEnabled = true
            }
        }
    }

    /**
     * Прогноз эффекта сценария по названию: true — включает розетку,
     * false — выключает, null — не знаем. Обновляет отображение сразу,
     * реальное состояние сервер подтвердит при следующем discovery.
     */
    private fun sceneEffectOn(name: String): Boolean? {
        val n = name.lowercase()
        return when {
            n.contains("эфир") && n.contains("запуск") -> true
            n.contains("эфир") && (n.contains("заверш") || n.contains("конец") ||
                n.contains("стоп") || n.contains("выключ")) -> false
            n.contains("запуск") -> true
            n.contains("заверш") || n.contains("стоп") ||
                n.contains("выключ") || n.contains("выкл") -> false
            else -> null
        }
    }

    /** Мгновенно обновить статусную строку, шторку и кэш после действия */
    private fun updateSocketVisual(on: Boolean) {
        if (simpleMode) {
            val dev = simpleSocket
            if (dev != null) {
                simpleSocket = dev.copy(state = on)
                val state = if (on) getString(R.string.socket_on) else getString(R.string.socket_off)
                setStatus(getString(R.string.socket_status_fmt, dev.name, state))
            }
            SimpleTuya.updateCachedSocketState(on)
        } else {
            val dev = socket
            if (dev != null) {
                val state = if (on) getString(R.string.socket_on) else getString(R.string.socket_off)
                setStatus(getString(R.string.socket_status_fmt, dev.optString("name"), state))
            }
        }
    }

    private fun showSheet(scenes: List<SceneRow>) {
        val dlg = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_socket, null)
        dlg.setContentView(view)
        val sheetBg = dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
        sheetBg?.background = ContextCompat.getDrawable(this, R.drawable.bg_glass_sheet)

        val tvName = view.findViewById<TextView>(R.id.tvSocketName)
        val sw = view.findViewById<SwitchMaterial>(R.id.swSocket)
        // программные обновления переключателя не должны отправлять команду
        var suppressToggle = false

        if (simpleMode) {
            val dev = simpleSocket
            if (dev != null) {
                tvName.text = dev.name
                sw.isEnabled = true
                sw.isChecked = dev.state == true
            } else {
                tvName.text = getString(R.string.socket_not_found)
                sw.isEnabled = false
            }
        } else {
            val dev = socket
            if (dev != null) {
                tvName.text = dev.optString("name")
                sw.isEnabled = true
                sw.isChecked = api.socketOn(dev)
            } else {
                tvName.text = getString(R.string.socket_not_found)
                sw.isEnabled = false
            }
        }

        sw.setOnCheckedChangeListener { _, checked ->
            if (suppressToggle) return@setOnCheckedChangeListener
            lifecycleScope.launch {
                try {
                    if (simpleMode) {
                        val d = simpleSocket ?: return@launch
                        SimpleTuya.control(d.id, checked)
                        updateSocketVisual(checked)
                    } else {
                        val d = socket ?: return@launch
                        api.setSocket(d.optString("id"), api.socketCode(d), checked)
                    }
                } catch (e: Exception) {
                    suppressToggle = true
                    sw.isChecked = !checked
                    suppressToggle = false
                    Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
            }
        }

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
                    sceneEffectOn(row.name)?.let { on ->
                        suppressToggle = true
                        sw.isChecked = on
                        suppressToggle = false
                        updateSocketVisual(on)
                    }
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, getString(R.string.error_fmt, e.message ?: ""), Toast.LENGTH_LONG).show()
                }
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
