package ru.kotovsk.iptvremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class SimpleTuyaException(message: String) : Exception(message)

data class SimpleDevice(
    val id: String,
    val name: String,
    val devType: String,
    val state: Boolean?
)

/**
 * "Простой режим": API приложения Smart Life (px1.tuya*.com/homeassistant/...).
 * Достаточно логина и пароля от приложения Smart Life — ключи Tuya не нужны.
 * Тот же протокол, что использует интеграция Tuya в Home Assistant до 2021 г.
 * Внимание: API неофициальный, Tuya может его изменить или отключить.
 */
object SimpleTuya {

    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun endpoint(): String = when (Prefs.smRegion) {
        "cn" -> "https://px1.tuyacn.com"
        "us" -> "https://px1.tuyaus.com"
        else -> "https://px1.tuyaeu.com"
    }

    /** Вход по логину/паролю Smart Life. Регион определяется по префиксу токена. */
    suspend fun login() = withContext(Dispatchers.IO) {
        if (Prefs.username.isBlank() || Prefs.password.isBlank()) {
            throw SimpleTuyaException("не заполнены логин и пароль Smart Life")
        }
        val form = FormBody.Builder()
            .add("userName", Prefs.username)
            .add("password", Prefs.password)
            .add("countryCode", Prefs.countryCode.ifBlank { "7" })
            .add("bizType", "smart_life")
            .add("from", "tuya")
            .build()
        val resp = client.newCall(
            Request.Builder().url(endpoint() + "/homeassistant/auth.do").post(form).build()
        ).execute().use { r -> JSONObject(r.body?.string() ?: "{}") }
        if (resp.optString("responseStatus") == "error") {
            throw SimpleTuyaException(resp.optString("errorMsg", "ошибка входа"))
        }
        val token = resp.optString("access_token")
        if (token.isBlank()) throw SimpleTuyaException("ответ сервера без access_token")

        // регион хранится в первых двух символах токена
        Prefs.smRegion = when (token.take(2)) {
            "AY" -> "cn"
            "EU" -> "eu"
            else -> "us"
        }
        Prefs.smToken = token
        Prefs.smRefresh = resp.optString("refresh_token")
        Prefs.smExpire = System.currentTimeMillis() + resp.optLong("expires_in", 7200) * 1000
    }

    private suspend fun refresh(): Boolean = withContext(Dispatchers.IO) {
        val refresh = Prefs.smRefresh
        if (refresh.isBlank()) return@withContext false
        val resp = client.newCall(
            Request.Builder()
                .url(endpoint() + "/homeassistant/access.do?grant_type=refresh_token&refresh_token=" + refresh)
                .get().build()
        ).execute().use { r -> JSONObject(r.body?.string() ?: "{}") }
        if (resp.optString("responseStatus") == "error") return@withContext false
        val token = resp.optString("access_token")
        if (token.isBlank()) return@withContext false
        Prefs.smToken = token
        Prefs.smRefresh = resp.optString("refresh_token", refresh)
        Prefs.smExpire = System.currentTimeMillis() + resp.optLong("expires_in", 7200) * 1000
        true
    }

    suspend fun ensureLogin() {
        if (Prefs.smToken.isBlank()) {
            login()
            return
        }
        val expiringSoon = System.currentTimeMillis() > Prefs.smExpire - 10 * 60_000
        if (expiringSoon && !refresh()) login()
    }

    /** Запрос к /homeassistant/skill: discovery или управление устройством */
    private suspend fun skillPost(
        headerName: String,
        namespace: String,
        retry: Boolean = true,
        buildPayload: (JSONObject) -> JSONObject
    ): JSONObject = withContext(Dispatchers.IO) {
        ensureLogin()
        val header = JSONObject()
            .put("name", headerName)
            .put("namespace", namespace)
            .put("payloadVersion", 1)
        val payload = buildPayload(JSONObject()).put("accessToken", Prefs.smToken)
        val body = JSONObject().put("header", header).put("payload", payload)
        val resp = client.newCall(
            Request.Builder().url(endpoint() + "/homeassistant/skill")
                .post(body.toString().toRequestBody(JSON)).build()
        ).execute().use { r -> JSONObject(r.body?.string() ?: "{}") }
        val respHeader = resp.optJSONObject("header")
        val code = respHeader?.optString("code") ?: ""
        if (code != "SUCCESS") {
            // протухший токен — обновляем и повторяем один раз
            if (retry && refresh()) {
                return@withContext skillPost(headerName, namespace, false, buildPayload)
            }
            val msg = respHeader?.optString("msg", code) ?: code
            throw SimpleTuyaException(if (msg.isNotBlank()) msg else "ошибка запроса: " + code)
        }
        resp
    }

    /** Сервер разрешает discovery не чаще одного раза в ~17 минут (1020 с) */
    private const val DISCOVERY_TTL_MS = 16 * 60_000L

    fun cacheDevices(devices: JSONArray) {
        Prefs.smDevicesCache = devices.toString()
        Prefs.smDiscoverAt = System.currentTimeMillis()
    }

    fun cachedDevices(): JSONArray? {
        if (Prefs.smDevicesCache.isBlank()) return null
        return try { JSONArray(Prefs.smDevicesCache) } catch (_: Exception) { null }
    }

    private fun cacheFresh(): Boolean =
        Prefs.smDiscoverAt > 0 && System.currentTimeMillis() - Prefs.smDiscoverAt < DISCOVERY_TTL_MS

    private fun isDiscoveryRateLimit(message: String?): Boolean {
        val m = message ?: return false
        return m.contains("discovery") && m.contains("seconds")
    }

    suspend fun discoverFresh(): Pair<JSONArray, Boolean> {
        if (cacheFresh()) {
            cachedDevices()?.let { return Pair(it, false) }
        }
        try {
            val d = discover()
            cacheDevices(d)
            return Pair(d, true)
        } catch (e: SimpleTuyaException) {
            val cached = cachedDevices()
            if (cached != null && isDiscoveryRateLimit(e.message)) {
                return Pair(cached, false)
            }
            throw e
        }
    }

    /** Список устройств и сценариев аккаунта */
    suspend fun discover(): JSONArray {
        val resp = skillPost("Discovery", "discovery", buildPayload = { it })
        return resp.optJSONObject("payload")?.optJSONArray("devices") ?: JSONArray()
    }

    /** Вкл/выкл розетки или запуск сценария (для сценария devId = id сценария) */
    suspend fun control(devId: String, on: Boolean) {
        skillPost("turnOnOff", "control", buildPayload = {
            it.put("devId", devId).put("value", if (on) "1" else "0")
        })
    }

    fun mapDevice(o: JSONObject): SimpleDevice {
        val data = o.optJSONObject("data")
        val st = data?.opt("state")
        val state: Boolean? = when (st) {
            is Boolean -> st
            is Int -> st != 0
            is Long -> st != 0L
            is String -> st == "true" || st == "1"
            else -> null
        }
        return SimpleDevice(
            id = o.optString("id", o.optString("devId")),
            name = o.optString("name"),
            devType = o.optString("dev_type"),
            state = state
        )
    }

    /** Первая розетка/выключатель в списке */
    fun findSocket(devices: JSONArray, preferredId: String = ""): SimpleDevice? {
        var first: SimpleDevice? = null
        for (i in 0 until devices.length()) {
            val d = mapDevice(devices.getJSONObject(i))
            if (d.id.isBlank()) continue
            if (d.devType == "switch") {
                if (preferredId.isNotBlank() && d.id == preferredId) return d
                if (first == null) first = d
            }
        }
        return first
    }

    /** Сценарии из списка устройств (dev_type = "scene") */
    fun sceneRows(devices: JSONArray): List<SceneRow> {
        val out = mutableListOf<SceneRow>()
        for (i in 0 until devices.length()) {
            val o = devices.getJSONObject(i)
            if (o.optString("dev_type") != "scene") continue
            val id = o.optString("id", o.optString("devId"))
            if (id.isNotBlank()) out.add(SceneRow("", id, o.optString("name")))
        }
        return out
    }

    /** Записать новое состояние розетки в кэш discovery (до следующего обновления с сервера) */
    fun updateCachedSocketState(on: Boolean) {
        val cached = cachedDevices() ?: return
        for (i in 0 until cached.length()) {
            val o = cached.getJSONObject(i)
            if (o.optString("dev_type") == "switch") {
                val data = o.optJSONObject("data") ?: JSONObject()
                data.put("state", on)
                o.put("data", data)
                Prefs.smDevicesCache = cached.toString()
                return
            }
        }
    }
}
