package io.github.huleboer.hearth

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class DeviceCode(val deviceCode: String, val userCode: String, val url: String, val intervalSec: Long, val expiresAt: Long)

/** Google's code-on-TV login. Each service has a login of its own, so that you only give access to what you use. */
abstract class GoogleLogin(
    private val store: KeyValue, private val client: OkHttpClient, private val oauth: String,
    private val service: String, private val refreshKey: String, private val scope: String,
) {
    private var accessToken: String? = null
    private var expiresAt = 0L

    var clientId: String
        get() = store.get("google_client_id").orEmpty()
        set(value) = store.put("google_client_id", value)
    var clientSecret: String
        get() = store.get("google_client_secret").orEmpty()
        set(value) = store.put("google_client_secret", value)
    val configured get() = clientId.isNotEmpty() && clientSecret.isNotEmpty()
    val loggedIn get() = store.get(refreshKey) != null

    open fun beginLogin(): DeviceCode = beginLogin(null)

    protected fun beginLogin(state: String?): DeviceCode {
        val json = post("device/code", *listOfNotNull("client_id" to clientId, "scope" to scope, state?.let { "state" to it }).toTypedArray())
        return DeviceCode(
            json.getString("device_code"), json.getString("user_code"),
            json.optString("verification_url").ifEmpty { "https://www.google.com/device" },
            json.optLong("interval", 5), System.currentTimeMillis() + json.optLong("expires_in", 1800) * 1000,
        )
    }

    enum class Poll { DONE, WAITING, SLOWER }

    fun pollLogin(code: DeviceCode): Poll = try {
        save(post("token", "client_id" to clientId, "client_secret" to clientSecret,
            "device_code" to code.deviceCode, "grant_type" to "urn:ietf:params:oauth:grant-type:device_code"))
        Poll.DONE
    } catch (e: ApiException) {
        when (e.error) {
            "authorization_pending" -> Poll.WAITING
            "slow_down" -> Poll.SLOWER
            else -> throw e
        }
    }

    @Synchronized
    open fun logout() {
        store.put(refreshKey, null)
        accessToken = null
    }

    @Synchronized
    protected fun validToken(): String {
        accessToken?.let { if (System.currentTimeMillis() < expiresAt) return it }
        val refresh = store.get(refreshKey) ?: throw LoginExpired(service)
        try {
            save(post("token", "client_id" to clientId, "client_secret" to clientSecret,
                "refresh_token" to refresh, "grant_type" to "refresh_token"))
        } catch (e: ApiException) {
            if (e.error != "invalid_grant") throw e
            store.put(refreshKey, null)
            accessToken = null
            throw LoginExpired(service)
        }
        return accessToken!!
    }

    protected fun post(path: String, vararg fields: Pair<String, String>) =
        client.json(Request.Builder().url("$oauth/$path").post(form(*fields)).build())
            ?: throw ApiException(204, "", "Google sent an empty answer")

    @Synchronized
    private fun save(json: JSONObject) {
        accessToken = json.getString("access_token")
        expiresAt = System.currentTimeMillis() + (json.optLong("expires_in", 3600) - 60) * 1000
        json.optString("refresh_token").takeIf { it.isNotEmpty() }?.let { store.put(refreshKey, it) }
    }
}
