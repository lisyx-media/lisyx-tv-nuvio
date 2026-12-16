package com.nuvio.tv.lisyx

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException

/**
 * A portal's live channel as one endless MPEG-TS stream.
 *
 * Stalker stream servers answer each request with only the last half minute or so of the channel,
 * sent at once, then close the connection: a player that stops there freezes after 30 to 40 seconds.
 * A box asks again. Each answer starts back in time, over bytes already received, so this source
 * reopens the link at every end and skips the packets already passed on: it finds the last ones
 * delivered in the new answer and resumes right after them.
 */
@OptIn(UnstableApi::class)
class LiveTsReconnectDataSource(
    private val upstream: DataSource,
    /** A new link for the channel when the current one is refused (its token expired). */
    private val renew: (String) -> String?,
) : DataSource {
    private var spec: DataSpec? = null
    private var opened = false

    // Complete packets ready for the player.
    private val out = ByteArray(PACKET * 512)
    private var outPos = 0
    private var outLen = 0
    private val chunk = ByteArray(PACKET * 512)
    private val partial = ByteArray(PACKET)
    private var partialLen = 0

    // The last packets passed on, oldest first, to find where a new answer catches up.
    private val recent = Array(MATCH) { ByteArray(PACKET) }
    private var recentCount = 0
    private var recentNext = 0
    private var syncing = false
    private var matched = 0
    private var skipped = 0L
    /** False when the stream is not packet-aligned TS: it is then passed on as it comes. */
    private var aligned = true
    private var emptyReconnects = 0
    private var deliveredSinceReconnect = false

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        upstream.open(dataSpec)
        opened = true
        return C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (outPos >= outLen) fill()
        val count = minOf(length, outLen - outPos)
        System.arraycopy(out, outPos, buffer, offset, count)
        outPos += count
        return count
    }

    private fun fill() {
        outPos = 0
        outLen = 0
        val read = try {
            upstream.read(chunk, 0, chunk.size)
        } catch (interrupted: InterruptedIOException) {
            throw interrupted
        } catch (failure: IOException) {
            Log.w(TAG, "Live stream read failed, reconnecting: ${failure.javaClass.simpleName}")
            C.RESULT_END_OF_INPUT
        }
        if (read == C.RESULT_END_OF_INPUT) {
            reconnect()
            return
        }
        if (!aligned) {
            System.arraycopy(chunk, 0, out, 0, read)
            outLen = read
            deliveredSinceReconnect = true
            return
        }
        var index = 0
        while (index < read) {
            val take = minOf(PACKET - partialLen, read - index)
            System.arraycopy(chunk, index, partial, partialLen, take)
            partialLen += take
            index += take
            if (partialLen == PACKET) {
                partialLen = 0
                packet(partial)
            }
        }
    }

    private fun packet(packet: ByteArray) {
        if (packet[0] != SYNC) {
            // Not TS as expected: stop matching and pass everything on.
            aligned = false
            syncing = false
            append(packet)
            return
        }
        if (syncing) {
            skipped += PACKET
            val expected = recent[(recentNext + matched) % MATCH]
            matched = when {
                packet.contentEquals(expected) -> matched + 1
                packet.contentEquals(recent[recentNext % MATCH]) -> 1
                else -> 0
            }
            if (matched == MATCH) {
                syncing = false
                Log.d(TAG, "Live stream resumed after ${skipped / 1024} KB already played")
            } else if (skipped > MAX_SKIP_BYTES) {
                // No overlap found: the answer starts after what was played. Carry on from here.
                syncing = false
                Log.d(TAG, "Live stream resumed without overlap")
            }
            return
        }
        append(packet)
        System.arraycopy(packet, 0, recent[recentNext], 0, PACKET)
        recentNext = (recentNext + 1) % MATCH
        recentCount = minOf(recentCount + 1, MATCH)
    }

    private fun append(packet: ByteArray) {
        System.arraycopy(packet, 0, out, outLen, PACKET)
        outLen += PACKET
        deliveredSinceReconnect = true
    }

    private fun reconnect() {
        val current = spec ?: throw IOException("Live stream not open")
        emptyReconnects = if (deliveredSinceReconnect) 0 else emptyReconnects + 1
        if (emptyReconnects > MAX_EMPTY_RECONNECTS) throw IOException("Live stream ended")
        deliveredSinceReconnect = false
        closeUpstream()
        // A packet cut by the end of the answer comes again, whole, in the next one.
        partialLen = 0
        syncing = aligned && recentCount == MATCH
        matched = 0
        skipped = 0
        if (emptyReconnects > 0) Thread.sleep(500L * emptyReconnects)
        val reopened = current.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build()
        try {
            upstream.open(reopened)
            opened = true
        } catch (interrupted: InterruptedIOException) {
            throw interrupted
        } catch (refused: IOException) {
            closeUpstream()
            val fresh = renew(current.uri.toString()) ?: throw refused
            Log.d(TAG, "Live stream link renewed")
            spec = reopened.buildUpon().setUri(Uri.parse(fresh)).build()
            upstream.open(spec!!)
            opened = true
        }
    }

    private fun closeUpstream() {
        if (opened) {
            opened = false
            runCatching { upstream.close() }
        }
    }

    override fun getUri(): Uri? = upstream.uri ?: spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        closeUpstream()
        spec = null
        outPos = 0
        outLen = 0
        partialLen = 0
        recentCount = 0
        recentNext = 0
        syncing = false
        aligned = true
        emptyReconnects = 0
    }

    class Factory(private val upstream: DataSource.Factory, private val renew: (String) -> String?) : DataSource.Factory {
        override fun createDataSource(): DataSource = LiveTsReconnectDataSource(upstream.createDataSource(), renew)
    }

    private companion object {
        const val TAG = "LisyxLiveStream"
        const val PACKET = 188
        const val SYNC = 0x47.toByte()
        const val MATCH = 4
        const val MAX_SKIP_BYTES = 64L * 1024 * 1024
        const val MAX_EMPTY_RECONNECTS = 5
    }
}
