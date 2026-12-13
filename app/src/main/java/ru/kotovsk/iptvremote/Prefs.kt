package ru.kotovsk.iptvremote

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    private lateinit var sp: SharedPreferences

    fun init(context: Context) {
        sp = context.applicationContext.getSharedPreferences("iptv_socket", Context.MODE_PRIVATE)
    }

    // ---------- Видео ----------
    var videoUrl: String
        get() = sp.getString("video_url", "http://91.244.170.227:5118/hls/live.m3u8")!!
        set(v) = sp.edit().putString("video_url", v).apply()

    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", true)
        set(v) = sp.edit().putBoolean("auto_start", v).apply()

    /** 0 — системная, 1 — светлая, 2 — тёмная */
    var themeMode: Int
        get() = sp.getInt("theme", 0)
        set(v) = sp.edit().putInt("theme", v).apply()

    /** Индекс акцентного цвета, 0..5 */
    var accent: Int
        get() = sp.getInt("accent", 0)
        set(v) = sp.edit().putInt("accent", v).apply()

    // ---------- Простой режим (API приложения Smart Life) ----------
    var smToken: String
        get() = sp.getString("sm_token", "")!!
        set(v) = sp.edit().putString("sm_token", v).apply()

    var smRefresh: String
        get() = sp.getString("sm_refresh", "")!!
        set(v) = sp.edit().putString("sm_refresh", v).apply()

    var smRegion: String
        get() = sp.getString("sm_region", "eu")!!
        set(v) = sp.edit().putString("sm_region", v).apply()

    var smDevicesCache: String
        get() = sp.getString("sm_devices_cache", "")!!
        set(v) = sp.edit().putString("sm_devices_cache", v).apply()

    var smSocketId: String
        get() = sp.getString("sm_socket_id", "")!!
        set(v) = sp.edit().putString("sm_socket_id", v).apply()

    var smDiscoverAt: Long
        get() = sp.getLong("sm_discover_at", 0)
        set(v) = sp.edit().putLong("sm_discover_at", v).apply()

    var smExpire: Long
        get() = sp.getLong("sm_expire", 0)
        set(v) = sp.edit().putLong("sm_expire", v).apply()

    // ---------- Tuya ----------
    var region: String
        get() = sp.getString("region", "eu")!!
        set(v) = sp.edit().putString("region", v).apply()

    val endpoint: String
        get() = when (region) {
            "cn" -> "https://openapi.tuyacn.com"
            "us" -> "https://openapi.tuyaus.com"
            "in" -> "https://openapi.tuyain.com"
            else -> "https://openapi.tuyaeu.com"
        }

    var clientId: String
        get() = sp.getString("client_id", "")!!
        set(v) = sp.edit().putString("client_id", v).apply()

    var clientSecret: String
        get() = sp.getString("client_secret", "")!!
        set(v) = sp.edit().putString("client_secret", v).apply()

    var schema: String
        get() = sp.getString("schema", "smartlife")!!
        set(v) = sp.edit().putString("schema", v).apply()

    var username: String
        get() = sp.getString("tuya_username", "")!!
        set(v) = sp.edit().putString("tuya_username", v).apply()

    var password: String
        get() = sp.getString("tuya_password", "")!!
        set(v) = sp.edit().putString("tuya_password", v).apply()

    var countryCode: String
        get() = sp.getString("country_code", "7")!!
        set(v) = sp.edit().putString("country_code", v).apply()

    var accessToken: String?
        get() = sp.getString("access_token", null)
        set(v) { sp.edit().putString("access_token", v).apply() }

    var uid: String
        get() = sp.getString("uid", "")!!
        set(v) = sp.edit().putString("uid", v).apply()

    var tokenExpire: Long
        get() = sp.getLong("token_expire", 0)
        set(v) = sp.edit().putLong("token_expire", v).apply()

    fun tuyaCredsFilled(): Boolean =
        clientId.isNotBlank() && clientSecret.isNotBlank() && username.isNotBlank() && password.isNotBlank()
}
