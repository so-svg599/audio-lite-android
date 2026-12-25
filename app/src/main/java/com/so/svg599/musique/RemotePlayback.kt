package com.so.svg599.musique

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File
import okhttp3.OkHttpClient
import java.net.URI
import java.util.concurrent.TimeUnit

@androidx.media3.common.util.UnstableApi
object RemotePlayback {
    @Volatile private var diskCache: SimpleCache? = null
    @Synchronized private fun cache(context: Context): SimpleCache {
        val stable = context.getSharedPreferences("player_settings", Context.MODE_PRIVATE).getBoolean("stable_playback", true)
        val limitBytes = if (stable) 200L * 1024 * 1024 else 256L * 1024 * 1024
        return diskCache ?: SimpleCache(File(context.cacheDir, "stream_media_cache"), LeastRecentlyUsedCacheEvictor(limitBytes)).also { diskCache = it }
    }

    private fun site(host: String): String = host.lowercase().split('.').takeLast(2).joinToString(".")

    fun dataSourceFactory(context: Context): DataSource.Factory {
        val stable = context.getSharedPreferences("player_settings", Context.MODE_PRIVATE).getBoolean("stable_playback", true)
        val client = OkHttpClient.Builder()
            .connectTimeout(if (stable) 20 else 15, TimeUnit.SECONDS)
            .readTimeout(if (stable) 20 else 45, TimeUnit.SECONDS)
            .callTimeout(if (stable) 90 else 75, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val requestWithAgent = chain.request().newBuilder()
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0")
                    .build()
                val request = requestWithAgent
                val auth = WebDavAuth.authorizationHeader()
                val davHost = runCatching { URI(WebDavAuth.baseUrl).host }.getOrNull()
                // Les identifiants pCloud ne partent que vers pCloud, jamais vers YouTube ou SoundCloud.
                val sendAuth = auth != null && davHost != null && site(request.url.host) == site(davHost)
                chain.proceed(if (sendAuth) request.newBuilder().header("Authorization", auth!!).build() else request)
            }.build()
        val http = OkHttpDataSource.Factory(client)
        val upstream = DataSource.Factory {
            val source = http.createDataSource()
            if (context.getSharedPreferences("player_settings", Context.MODE_PRIVATE).getBoolean("stable_playback", true))
                ChunkedRangeDataSource(source)
            else source
        }
        val cached = CacheDataSource.Factory().setCache(cache(context)).setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DataSource.Factory { RoutingRemoteDataSource(context, ResolvingDataSource.Factory(cached, StreamResolver).createDataSource()) }
    }
}
