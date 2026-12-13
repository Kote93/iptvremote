package ru.kotovsk.iptvremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class TuyaException(val code: Int, message: String) : Exception(message)

data class SceneRow(val homeId: String, val sceneId: String, val name: String)

/**
 * Клиент Tuya OpenAPI с подписью по схеме официального SDK:
 * sign = HMAC-SHA256(access_id + access_token + t + string_to_sign, secret)
 * string_to_sign = METHOD \n sha256(body) \n \n path[?query]
 */
class TuyaApi {

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun sha256Hex(data: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun md5Hex(data: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(data.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun hmacUpper(key: String, msg: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(msg.toByteArray(Charsets.UTF_8)).joinToString("") { "%02X".format(it) }
    }

    private fun signedHeaders(
        method: String,
        path: String,
        params: Map<String, String>,
        body: String,
        accessToken: String
    ): Pair<String, String> {
        var strToSign = method + "\n" + sha256Hex(body) + "\n\n" + path
        if (params.isNotEmpty()) {
            val q = params.toSortedMap().entries.joinToString("&") { it.key + "=" + it.value }
            strToSign += "?" + q
        }
        val t = System.currentTimeMillis().toString()
        val message = Prefs.clientId + accessToken + t + strToSign
        return hmacUpper(Prefs.clientSecret, message) to t
    }

    private suspend fun request(
        method: String,
        path: String,
        params: Map<String, String> = emptyMap(),
        body: JSONObject? = null,
        retry: Boolean = true
    ): JSONObject = withContext(Dispatchers.IO) {
        val tokenExpired = !Prefs.accessToken.isNullOrEmpty() &&
            Prefs.tokenExpire > 0 &&
            System.currentTimeMillis() > Prefs.tokenExpire - 60_000
        if (tokenExpired) {
            try { loginInternal() } catch (_: Exception) { /* попробуем со старым токеном */ }
        }

        val token = Prefs.accessToken ?: ""
        val bodyStr = body?.toString() ?: ""
        val (sign, t) = signedHeaders(method, path, params, bodyStr, token)

        var fullPath = path
        if (params.isNotEmpty()) {
            fullPath += "?" + params.entries.joinToString("&") {
                it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
            }
        }

        val builder = Request.Builder()
            .url(Prefs.endpoint + fullPath)
            .header("client_id", Prefs.clientId)
            .header("sign", sign)
            .header("sign_method", "HMAC-SHA256")
            .header("access_token", token)
            .header("t", t)
            .header("lang", "ru")
        when (method) {
            "POST" -> builder.post(bodyStr.toRequestBody(JSON))
            "PUT" -> builder.put(bodyStr.toRequestBody(JSON))
            else -> builder.get()
        }

        val pair = client.newCall(builder.build()).execute().use { resp ->
            resp.code to (resp.body?.string() ?: "{}")
        }
        val text = pair.second
        val obj = JSONObject(if (text.isBlank()) "{}" else text)

        if (obj.optInt("code") == 1010 && retry) {
            // токен отозван — перелогиниваемся и повторяем один раз
            loginInternal()
            return@withContext request(method, path, params, body, false)
        }
        obj
    }

    private suspend fun loginInternal() {
        if (!Prefs.tuyaCredsFilled()) {
            throw TuyaException(-1, "не заполнены данные Tuya (настройки)")
        }
        Prefs.accessToken = null
        val body = JSONObject()
            .put("username", Prefs.username)
            .put("password", md5Hex(Prefs.password))
            .put("country_code", Prefs.countryCode)
            .put("schema", Prefs.schema)
        val resp = request(
            "POST",
            "/v1.0/iot-01/associated-users/actions/authorized-login",
            body = body,
            retry = false
        )
        if (!resp.optBoolean("success")) {
            throw TuyaException(resp.optInt("code"), resp.optString("msg", "ошибка входа"))
        }
        val result = resp.getJSONObject("result")
        Prefs.accessToken = result.getString("access_token")
        Prefs.uid = result.optString("uid")
        Prefs.tokenExpire = System.currentTimeMillis() + result.optLong("expire_time", 7200) * 1000
    }

    suspend fun ensureLogin() {
        if (Prefs.accessToken.isNullOrEmpty() ||
            System.currentTimeMillis() > Prefs.tokenExpire - 60_000
        ) {
            loginInternal()
        }
    }

    private fun ensureSuccess(resp: JSONObject) {
        if (!resp.optBoolean("success")) {
            throw TuyaException(resp.optInt("code"), resp.optString("msg", "ошибка запроса"))
        }
    }

    suspend fun homes(): JSONArray {
        val resp = request("GET", "/v1.0/users/" + Prefs.uid + "/homes")
        ensureSuccess(resp)
        return resp.optJSONArray("result") ?: JSONArray()
    }

    suspend fun scenes(homeId: String): JSONArray {
        val resp = request("GET", "/v1.0/homes/" + homeId + "/scenes")
        ensureSuccess(resp)
        return resp.optJSONArray("result") ?: JSONArray()
    }

    /** Сценарии всех домов аккаунта */
    suspend fun allScenes(): List<SceneRow> {
        val out = mutableListOf<SceneRow>()
        val homes = homes()
        for (i in 0 until homes.length()) {
            val home = homes.getJSONObject(i)
            val homeId = home.optString("home_id")
            val arr = scenes(homeId)
            for (j in 0 until arr.length()) {
                val s = arr.getJSONObject(j)
                val id = s.optString("scene_id")
                val name = s.optString("name")
                if (id.isNotBlank()) out.add(SceneRow(homeId, id, name))
            }
        }
        return out
    }

    suspend fun triggerScene(homeId: String, sceneId: String) {
        val resp = request("POST", "/v1.0/homes/" + homeId + "/scenes/" + sceneId + "/trigger")
        ensureSuccess(resp)
    }

    suspend fun devices(): JSONArray {
        val resp = request("GET", "/v1.0/users/" + Prefs.uid + "/devices")
        ensureSuccess(resp)
        return resp.optJSONArray("result") ?: JSONArray()
    }

    /** Ищет первую розетку/выключатель в списке устройств */
    fun findSocket(devices: JSONArray): JSONObject? {
        for (i in 0 until devices.length()) {
            val d = devices.getJSONObject(i)
            val category = d.optString("category")
            val codes = mutableListOf<String>()
            val status = d.optJSONArray("status")
            if (status != null) {
                for (j in 0 until status.length()) {
                    codes.add(status.getJSONObject(j).optString("code"))
                }
            }
            val isSocket = category in listOf("cz", "kg", "kgcz") ||
                codes.contains("switch_1") || codes.contains("switch_led")
            if (isSocket && codes.isNotEmpty()) return d
        }
        return null
    }

    /** Код реле розетки */
    fun socketCode(device: JSONObject): String {
        val status = device.optJSONArray("status") ?: return "switch_1"
        val codes = mutableListOf<String>()
        for (j in 0 until status.length()) codes.add(status.getJSONObject(j).optString("code"))
        return if (codes.contains("switch_1")) "switch_1" else "switch_led"
    }

    fun socketOn(device: JSONObject): Boolean {
        val code = socketCode(device)
        val status = device.optJSONArray("status") ?: return false
        for (j in 0 until status.length()) {
            val s = status.getJSONObject(j)
            if (s.optString("code") == code) return s.optBoolean("value", false)
        }
        return false
    }

    suspend fun setSocket(deviceId: String, code: String, on: Boolean) {
        val body = JSONObject().put(
            "commands",
            JSONArray().put(JSONObject().put("code", code).put("value", on))
        )
        val resp = request("POST", "/v1.0/devices/" + deviceId + "/commands", body = body)
        ensureSuccess(resp)
    }
}
