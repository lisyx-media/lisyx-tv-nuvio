package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.util.concurrent.ConcurrentLinkedDeque

@OptIn(UnstableApi::class)
class LoggingDataSource(
    private val upstream: DataSource,
    private val site: String
) : DataSource by upstream, androidx.media3.common.ByteBufferDataReader {

    // Interface delegation only covers DataSource, so without these the cache sees an upstream that
    // cannot do buffer reads and throws once a read crosses from a cached span back to the network.
    override fun supportsByteBufferRead(): Boolean =
        upstream is androidx.media3.common.ByteBufferDataReader && upstream.supportsByteBufferRead()

    override fun read(buffer: java.nio.ByteBuffer, length: Int): Int =
        (upstream as androidx.media3.common.ByteBufferDataReader).read(buffer, length)

    override fun open(dataSpec: DataSpec): Long {
        // Lisyx: an IPTV portal allows one connection per account and answers 429 until the
        // previous one is closed on its side. Waiting here keeps the error from the player, whose
        // retry after a seek can lose the seek position and stall on "starting stream".
        var attempt = 0
        while (true) {
            try {
                return openOnce(dataSpec)
            } catch (e: androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != 429 || attempt >= TOO_MANY_REQUESTS_RETRIES) throw e
                attempt++
                runCatching { upstream.close() }
                try {
                    Thread.sleep(TOO_MANY_REQUESTS_BACKOFF_MS * attempt)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException()
                }
            }
        }
    }

    private fun openOnce(dataSpec: DataSpec): Long {
        val t0 = SystemClock.elapsedRealtime()
        val uriName = dataSpec.uri.path?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "stream"
        return try {
            val len = upstream.open(dataSpec)
            val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
            val line = "[$site] file=$uriName pos=${dataSpec.position} reqLen=${dataSpec.length} -> len=$len ms=$elapsed"
            Log.i("DS_OPEN", line)
            recordEvent(line)
            len
        } catch (e: Exception) {
            val elapsed = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L)
            val line = "[$site] file=$uriName pos=${dataSpec.position} FAILED ${e.javaClass.simpleName}: ${e.message} ms=$elapsed"
            Log.w("DS_OPEN", line)
            recordEvent(line)
            throw e
        }
    }
    override fun close() = upstream.close()

    companion object {
        private val recentLogs = ConcurrentLinkedDeque<String>()
        private const val MAX_RECENT_LOGS = 50
        private const val TOO_MANY_REQUESTS_RETRIES = 8
        private const val TOO_MANY_REQUESTS_BACKOFF_MS = 300L

        fun recordEvent(msg: String) {
            recentLogs.addLast(msg)
            while (recentLogs.size > MAX_RECENT_LOGS) {
                recentLogs.pollFirst()
            }
        }

        fun recentEvents(): List<String> = recentLogs.toList()
        fun clear() = recentLogs.clear()
    }
}

@OptIn(UnstableApi::class)
class LoggingDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val site: String
) : DataSource.Factory {
    override fun createDataSource(): DataSource = LoggingDataSource(upstream.createDataSource(), site)
}
