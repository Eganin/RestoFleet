package ru.restofleet.agent.data.provisioning

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import ru.restofleet.agent.domain.error.ProvisionError
import ru.restofleet.shared.kernel.Outcome
import ru.restofleet.shared.protocol.RfJson
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Общий HTTP провижининга и продления сертификата: `POST {baseUrl}{path}` с JSON, доверие [trust]; ответ 200/201
 * разбирает `parse`, иначе — класс отказа по `code` бэкенда (реш. 247) или HTTP-статусу; сетевые сбои — `tls_error`,
 * `timeout`, `no_network`. Тело и заголовок авторизации не логируются.
 */
internal class ProvisioningHttp(
    private val baseClient: OkHttpClient,
    private val trust: ProvisioningTrust,
    private val dispatcher: CoroutineDispatcher,
) {
    suspend fun <T> call(
        baseUrl: String,
        path: String,
        body: String,
        authorization: String?,
        parse: (String) -> Outcome<T, ProvisionError>,
    ): Outcome<T, ProvisionError> = withContext(dispatcher) {
        val url = baseUrl.toHttpUrlOrNull()?.newBuilder()?.addPathSegments(path.removePrefix("/"))?.build()
        val client = trust.client(baseClient)
        when {
            url == null -> Outcome.Failure(ProvisionError.InvalidBaseUrl)
            client is Outcome.Failure -> client
            else -> send((client as Outcome.Success).value, request(url.toString(), body, authorization), parse)
        }
    }

    private fun request(url: String, body: String, authorization: String?): Request = Request.Builder()
        .url(url)
        .header("Accept", JSON)
        .apply { authorization?.let { header("Authorization", it) } }
        .post(body.toRequestBody(JSON.toMediaType()))
        .build()

    private suspend fun <T> send(
        client: OkHttpClient,
        request: Request,
        parse: (String) -> Outcome<T, ProvisionError>,
    ): Outcome<T, ProvisionError> =
        try {
            client.newCall(request).await().use { response ->
                if (response.code == HTTP_CREATED || response.code == HTTP_OK) {
                    parse(response.body.string())
                } else {
                    Outcome.Failure(refusal(response))
                }
            }
        } catch (e: IOException) {
            Outcome.Failure(classify(e))
        }

    private fun refusal(response: Response): ProvisionError {
        val serverCode = errorCode(response)
        return when {
            serverCode == "token_invalid" -> ProvisionError.CodeInvalid
            serverCode == "token_used" -> ProvisionError.CodeUsed
            serverCode == "token_expired" -> ProvisionError.CodeExpired
            serverCode == "rate_limited" || response.code == HTTP_TOO_MANY ->
                ProvisionError.RateLimited(response.header("Retry-After")?.trim()?.toLongOrNull())
            serverCode in UNAVAILABLE || response.code >= HTTP_SERVER_ERROR -> ProvisionError.ServerUnavailable
            else -> ProvisionError.Rejected(serverCode ?: "http_${response.code}")
        }
    }

    /** `code` из тела `{code, message}` (реш. 247); тело без JSON (страница nginx) — `null`. */
    private fun errorCode(response: Response): String? = try {
        val json = RfJson.parseToJsonElement(response.body.string()) as? JsonObject
        (json?.get("code") as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { CODE.matches(it) }
    } catch (_: SerializationException) {
        null
    } catch (_: IOException) {
        null
    }

    /**
     * Причины и подавленные исключения тоже: OkHttp перебирает адреса хоста (IPv4 и IPv6 у `localhost`) и бросает сбой
     * последнего маршрута, а отказ TLS первого лежит в `suppressed`.
     */
    private fun classify(e: IOException): ProvisionError {
        val chain = generateSequence<Throwable>(e) { it.cause }.take(MAX_CAUSE_DEPTH)
            .flatMap { sequenceOf(it) + it.suppressed.asSequence() }
            .toList()
        return when {
            chain.any { it is SSLException || it is CertificateException } -> ProvisionError.Tls
            chain.any { it is SocketTimeoutException || (it is InterruptedIOException && it.message == TIMEOUT) } ->
                ProvisionError.Timeout
            else -> ProvisionError.NoNetwork
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, value, _ -> value.close() }
            }
        })
    }

    private companion object {
        const val JSON = "application/json"
        const val HTTP_OK = 200
        const val HTTP_CREATED = 201
        const val HTTP_TOO_MANY = 429
        const val HTTP_SERVER_ERROR = 500
        const val TIMEOUT = "timeout"
        const val MAX_CAUSE_DEPTH = 8
        val UNAVAILABLE = setOf("broker_unavailable", "unavailable")
        val CODE = Regex("^[a-z0-9_]{1,64}$")
    }
}
