package ru.kotovsk.iptvremote

import android.content.Intent
import android.graphics.Bitmap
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
    private var wasPlaying = false
    private var airPending: Boolean? = null
    private var airStreak = 0
    private var airOn: Boolean? = null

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
        hideSystemBars()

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

    /** Верхний статус-бар виден (как на остальных экранах), нижний навбар скрыт и появляется по свайпу */
    private fun hideSystemBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.hide(WindowInsetsCompat.Type.navigationBars())
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        if (player == null || playerUrl != Prefs.videoUrl) {
            setupPlayer()
        }
        // возврат из настроек/фона: продолжаем эфир, если он не был остановлен самим пользователем
        if (wasPlaying) {
            player?.playWhenReady = true
            wasPlaying = false
        }
        refreshSocketState()
        startBlurLoop()
    }

    override fun onPause() {
        super.onPause()
        wasPlaying = player?.playWhenReady == true
        player?.playWhenReady = false
        blurRunnable?.let { blurHandler.removeCallbacks(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
        blurRunnable?.let { blurHandler.removeCallbacks(it) }
    }

    private fun refreshSocketState() {
        if (simpleMode) {
            lifecycleScope.launch {
                try {
                    val devices = SimpleTuya.discoverFresh().first
                    val dev = SimpleTuya.findSocket(devices, Prefs.smSocketId)
                    simpleScenes = SimpleTuya.sceneRows(devices)
                    if (dev != null) {
                        simpleSocket = dev
                    }
                } catch (e: Exception) {
                    // панель показывает только эфир — состояние розетки видно в шторке
                }
            }
            return
        }
        if (!Prefs.tuyaCredsFilled()) return
        lifecycleScope.launch {
            try {
                api.ensureLogin()
                api.findSocket(api.devices())?.let { socket = it }
            } catch (e: Exception) {
                // панель показывает только эфир — состояние розетки видно в шторке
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
                        // w/4 — хватает и стеклу, и детекции заставки по краям кадра
                        val bmp = tv.getBitmap(tv.width / 4, tv.height / 4)
                        if (bmp != null) {
                            iv.setImageBitmap(bmp)
                            var candidate = analyseAir(bmp)
                            if (player?.playbackState != Player.STATE_READY || player?.playWhenReady != true) {
                                candidate = false
                            }
                            updateAirIndicator(candidate)
                        } else {
                            updateAirIndicator(false)
                        }
                    } catch (e: Exception) {
                        // кадр пока недоступен — просто пропускаем
                    }
                } else {
                    updateAirIndicator(false)
                }
                blurHandler.postDelayed(this, 1000)
            }
        }
        blurRunnable = r
        blurHandler.postDelayed(r, 700)
    }

    /**
     * Определяет, идёт ли эфир, по снимку кадра.
     * Выкл (false) — только если совпали признаки заставки КТВ 8:
     * почти весь кадр тёмный И (зелень у обоих краёв ИЛИ зелёный логотип в центре).
     * Пороги сняты по реальным скриншотам заставки: полосы тёмно-зелёные (g 30-60),
     * тёмных пикселей ~96%, зелени в центре ~7%.
     */
    private fun analyseAir(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w < 20 || h < 10) return false
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        fun darkShare(x0: Int, x1: Int): Float {
            var n = 0
            var dk = 0
            for (y in 0 until h) for (x in x0 until x1) {
                val c = px[y * w + x]
                val mx = maxOf((c shr 16) and 0xFF, maxOf((c shr 8) and 0xFF, c and 0xFF))
                n++
                if (mx < 80) dk++
            }
            return if (n == 0) 0f else dk.toFloat() / n
        }

        /** Доля зелёных пикселей в одном столбце — полосы заставки узкие, мерим по колонкам */
        fun colGreen(x: Int): Float {
            var g = 0
            for (y in 0 until h) {
                val c = px[y * w + x]
                val r = (c shr 16) and 0xFF
                val gr = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (gr > 60 && gr > r && gr > b) g++
            }
            return g.toFloat() / h
        }

        fun greenShareCenter(): Float {
            var n = 0
            var g = 0
            for (y in 0 until h) for (x in w / 3 until w - w / 3) {
                val c = px[y * w + x]
                val r = (c shr 16) and 0xFF
                val gr = (c shr 8) and 0xFF
                val b = c and 0xFF
                n++
                if (gr > r + 20 && gr > b + 20 && gr > 90) g++
            }
            return if (n == 0) 0f else g.toFloat() / n
        }

        if (darkShare(0, w) <= 0.90f) return true
        val band = (w * 0.05f).toInt().coerceAtLeast(2)
        var leftMax = 0f
        var rightMax = 0f
        for (x in 0 until band) {
            leftMax = maxOf(leftMax, colGreen(x))
            rightMax = maxOf(rightMax, colGreen(w - 1 - x))
        }
        val center = greenShareCenter()
        return !(leftMax > 0.6f && rightMax > 0.6f || center > 0.03f)
    }

    /** Обновление индикатора: состояние меняется только после двух одинаковых кадров подряд */
    private fun updateAirIndicator(candidate: Boolean) {
        if (airPending == candidate) airStreak++ else {
            airPending = candidate
            airStreak = 1
        }
        if (airStreak >= 2) {
            if (airOn != candidate) {
                airOn = candidate
                findViewById<LedView>(R.id.ledStatus).setState(candidate)
            }
        }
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

    /** Мгновенно обновить кэш состояния розетки после действия (свитч в шторке уже выставлен) */
    private fun updateSocketVisual(on: Boolean) {
        if (simpleMode) {
            simpleSocket = simpleSocket?.copy(state = on)
            SimpleTuya.updateCachedSocketState(on)
        }
    }

    private fun showSheet(scenes: List<SceneRow>) {
        val dlg = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_socket, null)
        dlg.setContentView(view)
        // наш стеклянный слой внутри разметки — контейнеру шторки фон не нужен
        dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.background = null

        // живой блюр кадра за стеклом шторки (как под нижней панелью)
        val ivBlur = view.findViewById<ImageView>(R.id.sheetBlur)
        val radius = 28f * resources.displayMetrics.density
        ivBlur.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, radius)
            }
        }
        ivBlur.clipToOutline = true
        if (Build.VERSION.SDK_INT >= 31) {
            ivBlur.setRenderEffect(RenderEffect.createBlurEffect(26f, 26f, Shader.TileMode.CLAMP))
        }
        dlg.window?.attributes = dlg.window?.attributes?.apply { dimAmount = 0.12f }
        val sheetBlurTask = object : Runnable {
            override fun run() {
                if (!dlg.isShowing) return
                val tv = textureView ?: findTextureView(findViewById<View>(R.id.playerView))
                textureView = tv
                if (tv != null && tv.width > 0) {
                    try {
                        val bmp = tv.getBitmap(tv.width / 4, tv.height / 4)
                        if (bmp != null) ivBlur.setImageBitmap(bmp)
                    } catch (e: Exception) {
                        // кадр пока недоступен — просто пропускаем
                    }
                }
                blurHandler.postDelayed(this, 700)
            }
        }
        blurHandler.postDelayed(sheetBlurTask, 100)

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
