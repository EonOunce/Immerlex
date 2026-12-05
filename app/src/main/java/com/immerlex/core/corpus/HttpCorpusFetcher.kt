package com.immerlex.core.corpus

import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 取网页用的那一次 GET：只把字节与它自称的类型交回来，不认识 HTML，也不写任何本机状态。
 * 失败一律折成带 [CorpusFailure] 的异常，中文文案在 app/ui 那头按机器码措辞。
 *
 * 一篇网页比一片素材包大得多（几十 KB 到几 MB），所以读超时给到 60 秒；
 * 一个链接只发一次请求，超时了就是超时，不在这里悄悄重试——重试是用户再点一次的事。
 */
class HttpCorpusFetcher(
    private val http: OkHttpClient = buildClient(),
) : CorpusFetch {

    override suspend fun get(url: String): CorpusResponse = withContext(Dispatchers.IO) {
        val response = runCatching { http.newCall(Request.Builder().url(url).build()).execute() }
            .getOrElse { throw CorpusFetchException(classify(it), "${it.javaClass.simpleName}: ${it.message.orEmpty()}") }
        response.use {
            when {
                !it.isSuccessful -> throw CorpusFetchException(
                    CorpusFailure.HTTP,
                    "GET $url -> HTTP ${it.code}",
                    httpStatus = it.code,
                )
                else -> CorpusResponse(
                    bytes = it.body?.bytes()
                        ?: throw CorpusFetchException(CorpusFailure.HTTP, "$url has no body"),
                    contentType = it.header("Content-Type").orEmpty(),
                )
            }
        }
    }

    private companion object {
        fun classify(e: Throwable): CorpusFailure = when (e) {
            is SSLException -> CorpusFailure.TLS
            is SocketTimeoutException -> CorpusFailure.TIMEOUT
            else -> CorpusFailure.UNREACHABLE
        }

        fun buildClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
