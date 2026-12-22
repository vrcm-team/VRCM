package io.github.vrcmteam.vrcm.network.supports

import io.github.vrcmteam.vrcm.core.shared.AppConst
import io.github.vrcmteam.vrcm.core.shared.SharedFlowCentre
import io.github.vrcmteam.vrcm.network.api.attributes.VRC_API_BASE
import io.ktor.client.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.websocket.*
import io.ktor.client.request.*
import io.ktor.client.statement.request
import io.ktor.client.utils.HttpRequestCreated
import io.ktor.client.utils.HttpResponseReceiveFailed
import io.ktor.http.*
import io.ktor.serialization.kotlinx.*
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.seconds

private const val RATE_LIMIT_MAX_RETRIES = 5
private const val RATE_LIMIT_BASE_DELAY_MILLIS = 1_000L
private const val RATE_LIMIT_MAX_DELAY_MILLIS = 60_000L

/**
 * 默认的http client配置
 */
internal fun HttpClientConfig<*>.configureApiClient(
    apiNoticeCenter: ApiNoticeCenter,
    webSocketJson: Json = Json,
    onResponseParseError: (sanitized: Throwable, original: Throwable) -> Unit = { _, _ -> },
    retryDelay: (suspend (Long) -> Unit)? = null,
) {
    defaultRequest { url.takeFrom(VRC_API_BASE) }
    // retry five times with exponential backoff.
    // Retrying mutations automatically could repeat a user action after an uncertain response.
    install(HttpRequestRetry) {
        retryIf(maxRetries = RATE_LIMIT_MAX_RETRIES) { request, response ->
            request.method in setOf(HttpMethod.Get, HttpMethod.Head) &&
                response.status == HttpStatusCode.TooManyRequests
        }
        delayMillis { retryCount ->
            val retryAfterMillis = response?.headers?.get(HttpHeaders.RetryAfter)
                ?.trim()
                ?.toLongOrNull()
                ?.takeIf { it >= 0L }
                ?.coerceAtMost(RATE_LIMIT_MAX_DELAY_MILLIS / 1_000L)
                ?.times(1_000L)

            retryAfterMillis ?: (RATE_LIMIT_BASE_DELAY_MILLIS shl (retryCount - 1))
                .coerceAtMost(RATE_LIMIT_MAX_DELAY_MILLIS)
        }
        retryDelay?.let { delay(it) }
    }
    HttpResponseValidator {
        validateResponse { response ->
            if (response.status == HttpStatusCode.TooManyRequests) {
                apiNoticeCenter.publish(ApiNotice.RateLimited)
            }
        }
    }
    install("ApiResponseHandling") {
        // 仅在本地请求属性记录会话代次，防止切换账号后展示上一会话的响应正文。
        monitor.subscribe(HttpRequestCreated) { request ->
            SharedFlowCentre.currentSession.value?.token?.let { session ->
                request.attributes.put(RequestSessionGeneration, session.generation)
            }
        }
        // 此客户端也用于第三方服务。有些接口直接解码错误响应，需按实际收到的响应筛选。
        val api = VRC_API_BASE
        monitor.subscribe(HttpResponseReceiveFailed) { failure ->
            val response = failure.response
            val url = response.request.url
            if (!response.status.isSuccess() ||
                url.protocol != api.protocol || url.host != api.host || url.port != api.port ||
                !url.encodedPath.startsWith(api.encodedPath)
            ) return@subscribe

            apiResponseParseError(failure.cause, url.encodedPath)?.let { (sanitized, original) ->
                onResponseParseError(sanitized, original)
            }
        }
    }
    // http timeout超时时间
    // 注意：socketTimeoutMillis 会同时作用于 HTTP 和 WebSocket 连接
    // WebSocket 是长连接，socket 超时必须大于 pingInterval，否则会被提前断开
    install(HttpTimeout) {
        requestTimeoutMillis = 15000
        connectTimeoutMillis = 15000
        socketTimeoutMillis = 120_000
    }
    // websocket
    install(WebSockets){
        // json 序列化配置
        contentConverter = KotlinxWebsocketSerializationConverter(webSocketJson)
        // ping间隔（保持连接活跃，必须小于 socketTimeoutMillis）
        pingInterval = 30.seconds
    }
    // VRChat 要求以"应用名/版本 联系方式"标识调用方；HTTP、WebSocket 与图片加载共用此 client
    install(UserAgent) {
        agent = AppConst.APP_USER_AGENT
    }
}
