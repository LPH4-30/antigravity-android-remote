package com.antigravity.remote.data.network

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Lightweight, dependency-free authenticated image loader backed by OkHttp, BitmapFactory,
 * and an in-memory LruCache keyed by resolved URL. Works over both LAN HTTP and Cloudflare HTTPS.
 */
class AuthenticatedImageLoader(
    private val httpClient: OkHttpClient = defaultImageHttpClient(),
    maxCacheKb: Int = defaultCacheSizeKb()
) {
    private val memoryCache = object : LruCache<String, Bitmap>(maxCacheKb.coerceAtLeast(1024)) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun resolveUrl(baseUrl: String, attachmentUrl: String): String {
        val raw = attachmentUrl.trim()
        if (raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            return raw
        }
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) return raw
        val cleanPath = if (raw.startsWith("/")) raw else "/$raw"
        return "$cleanBase$cleanPath"
    }

    fun getCached(resolvedUrl: String): Bitmap? =
        if (resolvedUrl.isBlank()) null else memoryCache.get(resolvedUrl)

    fun clearCache() {
        memoryCache.evictAll()
    }

    suspend fun loadBitmap(
        baseUrl: String,
        token: String,
        attachmentUrl: String,
        maxDimensionPx: Int = DEFAULT_MAX_DIMENSION_PX
    ): Result<Bitmap> {
        val resolvedUrl = resolveUrl(baseUrl, attachmentUrl)
        if (resolvedUrl.isBlank()) {
            return Result.failure(IllegalArgumentException("图片地址为空"))
        }
        getCached(resolvedUrl)?.let { return Result.success(it) }

        return withContext(Dispatchers.IO) {
            runCatching {
                val requestBuilder = Request.Builder()
                    .url(resolvedUrl)
                    .get()
                if (token.isNotBlank()) {
                    requestBuilder.header("Authorization", "Bearer $token")
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("加载图片失败（HTTP ${response.code}）")
                    }
                    val bytes = response.body?.bytes()
                        ?: throw IOException("图片响应体为空")
                    val bitmap = decodeSampledBitmap(bytes, maxDimensionPx)
                        ?: throw IOException("无法解码图片数据")
                    memoryCache.put(resolvedUrl, bitmap)
                    bitmap
                }
            }
        }
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        val rawWidth = boundsOpts.outWidth
        val rawHeight = boundsOpts.outHeight

        var sampleSize = 1
        if (rawWidth > 0 && rawHeight > 0 && maxDimensionPx > 0) {
            while ((rawWidth / sampleSize) > maxDimensionPx || (rawHeight / sampleSize) > maxDimensionPx) {
                sampleSize *= 2
            }
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    companion object {
        const val DEFAULT_MAX_DIMENSION_PX = 2048

        val Default: AuthenticatedImageLoader by lazy { AuthenticatedImageLoader() }

        private fun defaultCacheSizeKb(): Int {
            val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
            return (maxMemoryKb / 8).coerceIn(4 * 1024, 32 * 1024)
        }

        private fun defaultImageHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
