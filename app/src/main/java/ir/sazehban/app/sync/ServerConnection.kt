package ir.sazehban.app.sync

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Offline-first server routing. Local Room remains the source of truth while
 * the server endpoint is optional and replaceable without changing data schemas.
 */
enum class SyncExecutionMode {
    OFFLINE_ONLY,
    OFFLINE_FIRST,
    SERVER_PREFERRED
}

data class ServerEndpoint private constructor(val baseUrl: String) {
    companion object {
        fun parse(raw: String, allowLoopbackHttp: Boolean = false): ServerEndpoint? {
            val value = raw.trim().trimEnd('/')
            if (value.isEmpty()) return null
            return try {
                val uri = URI(value)
                val scheme = uri.scheme?.lowercase()
                val host = uri.host?.lowercase()
                val port = uri.port
                val hasEmptyExplicitPort = uri.rawAuthority?.endsWith(":") == true
                val validPort = !hasEmptyExplicitPort && (port == -1 || port in 1..65535)
                val secure = scheme == "https"
                val loopback = allowLoopbackHttp && scheme == "http" &&
                    (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]")
                if ((!secure && !loopback) || host.isNullOrBlank() || !validPort ||
                    uri.userInfo != null || uri.query != null || uri.fragment != null
                ) null else ServerEndpoint(value)
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class ServerRoutingDecision(
    val useLocalStorage: Boolean,
    val mayAttemptServer: Boolean,
    val endpoint: ServerEndpoint?
)

object ServerConnectionPolicy {
    const val PREFERENCES_FILE = "sazehban_server"
    const val ENDPOINT_KEY = "base_url"
    const val MODE_KEY = "execution_mode"

    fun endpoint(context: Context, allowLoopbackHttp: Boolean = false): ServerEndpoint? {
        val raw = context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
            .getString(ENDPOINT_KEY, "").orEmpty()
        return ServerEndpoint.parse(raw, allowLoopbackHttp)
    }

    /** Save a replaceable endpoint; blank clears it and returns the client to offline-only transport. */
    fun saveEndpoint(context: Context, raw: String, allowLoopbackHttp: Boolean = false): Boolean {
        val value = raw.trim()
        if (value.isNotEmpty() && ServerEndpoint.parse(value, allowLoopbackHttp) == null) return false
        return context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
            .edit().putString(ENDPOINT_KEY, value).commit()
    }

    fun saveMode(context: Context, mode: SyncExecutionMode): Boolean =
        context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
            .edit().putString(MODE_KEY, mode.name).commit()

    fun mode(context: Context): SyncExecutionMode {
        val raw = context.getSharedPreferences(PREFERENCES_FILE, Context.MODE_PRIVATE)
            .getString(MODE_KEY, SyncExecutionMode.OFFLINE_FIRST.name)
        return runCatching { SyncExecutionMode.valueOf(raw.orEmpty()) }
            .getOrDefault(SyncExecutionMode.OFFLINE_FIRST)
    }

    fun decide(
        mode: SyncExecutionMode,
        endpoint: ServerEndpoint?,
        networkAvailable: Boolean
    ): ServerRoutingDecision = when (mode) {
        SyncExecutionMode.OFFLINE_ONLY ->
            ServerRoutingDecision(useLocalStorage = true, mayAttemptServer = false, endpoint = null)
        SyncExecutionMode.OFFLINE_FIRST ->
            ServerRoutingDecision(
                useLocalStorage = true,
                mayAttemptServer = networkAvailable && endpoint != null,
                endpoint = endpoint.takeIf { networkAvailable }
            )
        SyncExecutionMode.SERVER_PREFERRED ->
            ServerRoutingDecision(
                useLocalStorage = true,
                mayAttemptServer = networkAvailable && endpoint != null,
                endpoint = endpoint.takeIf { networkAvailable }
            )
    }
}

/** Lightweight reachability check only; it does not claim that sync/auth is implemented. */
class ServerHealthClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
) {
    fun check(endpoint: ServerEndpoint): Boolean {
        val request = Request.Builder()
            .url("${endpoint.baseUrl}/health")
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (_: Exception) {
            false
        }
    }
}
