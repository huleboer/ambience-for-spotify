package io.github.huleboer.hearth

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, val error: String, message: String, val retryAfter: Int = 0) : IOException(message)

/** The saved login is no longer valid; the user has to log in again. */
class LoginExpired(service: String) : IOException("Your $service login has expired. Please log in again.")

/** Never lets a redirect lead from https to plain http, since the requests may carry a login. */
val http: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).followSslRedirects(false).build()

fun form(vararg fields: Pair<String, String>) =
    FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()

/** Returns null for an empty (204) answer and throws [ApiException] on failure. */
fun OkHttpClient.json(request: Request): JSONObject? = newCall(request).execute().use { response ->
    val body = response.body.string()
    val json = runCatching { JSONObject(body) }.getOrNull()
    if (!response.isSuccessful) {
        // OAuth endpoints answer {"error": "..."}; the data APIs answer {"error": {"message": ...}}.
        val nested = json?.optJSONObject("error")
        val error = if (nested != null) nested.optString("status") else json?.optString("error").orEmpty()
        val text = nested?.optString("message") ?: json?.optString("error_description").orEmpty().ifEmpty { error }
        throw ApiException(response.code, error, text.ifEmpty { "HTTP ${response.code}" },
            response.header("Retry-After")?.toIntOrNull() ?: 0)
    }
    json
}
