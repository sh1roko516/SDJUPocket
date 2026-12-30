package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.core.network.consumeCancellable
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal enum class SchoolError { DENIED, EXPIRED, UNAVAILABLE, SELECTION_DAMAGED, REAUTH, TERM }
internal class SchoolFailure(val reason: SchoolError) : Exception()
internal class SchoolTrialFailure(val failure: ComputeResult.Failure) : IllegalArgumentException()

internal fun interface SchoolTransport {
    suspend fun query(account: String, operation: String, params: Map<String, String>): String
}

/** Routes come only from the host's trusted school policy, never an imported manifest. */
internal class SchoolRoute(address: String, parameters: Map<String, Set<String>>) {
    val endpoint = address.toHttpUrl()
    private val allowed = parameters.mapValues { it.value.toSet() }

    init {
        require(endpoint.isHttps && endpoint.port == 443 && endpoint.toString() == address)
        require(endpoint.username.isEmpty() && endpoint.password.isEmpty())
        require(endpoint.query == null && endpoint.fragment == null)
        require(endpoint.encodedPath.matches(Regex("(/[a-zA-Z0-9_.-]+)+")))
    }

    fun resolve(params: Map<String, String>): HttpUrl {
        if (params.keys != allowed.keys) throw SchoolFailure(SchoolError.DENIED)
        val url = endpoint.newBuilder()
        for ((key, values) in allowed) {
            val value = params[key]?.takeIf { it in values } ?: throw SchoolFailure(SchoolError.DENIED)
            url.addQueryParameter(key, value)
        }
        return url.build()
    }
}

/**
 * Read-only requests share neither a cookie jar nor an authenticated client with the app.
 * An offline responder runs before DNS and sockets. The same policy and body limits apply.
 */
internal class SchoolHttpTransport(
    routes: Map<String, SchoolRoute>,
    private val session: (account: String, endpoint: HttpUrl) -> Cookie?,
    offline: Interceptor? = null,
) : SchoolTransport {
    private val routes = routes.toMap()
    private val client by lazy {
        OkHttpClient.Builder()
            .handleNetworkDenial()
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .cookieJar(CookieJar.NO_COOKIES)
            .callTimeout(4, TimeUnit.SECONDS)
            .apply {
                if (offline != null) {
                    addInterceptor(offline)
                    addInterceptor { throw SchoolFailure(SchoolError.DENIED) }
                }
            }.build()
    }

    override suspend fun query(account: String, operation: String, params: Map<String, String>): String {
        currentCoroutineContext().ensureActive()
        try {
            val route = routes[operation] ?: throw SchoolFailure(SchoolError.DENIED)
            val url = route.resolve(params)
            val cookie = session(account, route.endpoint) ?: throw SchoolFailure(SchoolError.EXPIRED)
            if (cookie.expiresAt <= System.currentTimeMillis()) throw SchoolFailure(SchoolError.EXPIRED)
            if (!cookie.hostOnly || !cookie.secure || !cookie.matches(url) ||
                cookie.value.isBlank() || ';' in cookie.value || !COOKIE_NAME.matches(cookie.name)
            ) throw SchoolFailure(SchoolError.DENIED)
            val request = Request.Builder().url(url).get()
                .header("Accept", "application/json")
                .header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-store")
                .header("Cookie", "${cookie.name}=${cookie.value}")
                .build()
            return client.newCall(request).consumeCancellable { response ->
                response.checkedBody(url, cookie.value)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: SchoolFailure) {
            throw failure
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            // Network errors may contain request URLs and headers. Never forward their text.
            throw SchoolFailure(SchoolError.UNAVAILABLE)
        }
    }

    private fun Response.checkedBody(url: HttpUrl, credential: String): String {
        if (priorResponse != null || request.url != url || request.method != "GET") {
            throw SchoolFailure(SchoolError.DENIED)
        }
        when (code) {
            401 -> throw SchoolFailure(SchoolError.EXPIRED)
            403 -> throw SchoolFailure(SchoolError.DENIED)
            200 -> Unit
            else -> throw SchoolFailure(SchoolError.UNAVAILABLE)
        }
        val encoding = headers("Content-Encoding")
        require(encoding.isEmpty() || encoding.singleOrNull().equals("identity", ignoreCase = true))
        require(JSON_UTF8.matches(headers("Content-Type").single()))
        val value = requireNotNull(body)
        require(value.contentLength() <= LIMIT && !value.source().request(LIMIT + 1L))
        val text = value.bytes().decodeToString(throwOnInvalidSequence = true)
        require(text.isNotBlank() && credential !in text)
        return text
    }

    private companion object {
        const val LIMIT = 2048
        val COOKIE_NAME = Regex("[A-Za-z0-9_.-]+")
        val JSON_UTF8 = Regex(
            """application/json(?:[ \t]*;[ \t]*charset[ \t]*=[ \t]*(?:utf-?8|"utf-?8"))?""",
            RegexOption.IGNORE_CASE,
        )
    }
}
