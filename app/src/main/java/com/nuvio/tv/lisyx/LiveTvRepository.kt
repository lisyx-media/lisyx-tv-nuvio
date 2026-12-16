package com.nuvio.tv.lisyx

import android.content.Context
import com.nuvio.app.features.lisy.LisyPortal
import com.nuvio.app.features.lisy.LisyServer
import com.nuvio.app.features.lisy.LiveTvChannel
import com.nuvio.app.features.lisy.LiveTvProgram
import com.nuvio.app.features.lisy.requiresParentalPin
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The channel lineups of the IPTV servers, as Lisyx Desktop caches them: kept for six hours, on disk
 * by country so that opening the TV tab reads a few hundred channels instead of decoding the portal's
 * whole lineup (21 000 channels on large portals), and in memory between two visits of the tab.
 */
@Singleton
class LiveTvRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    data class Lineup(val countries: List<String>, val channels: List<LiveTvChannel>, val savedAt: Long) {
        val stale: Boolean get() = System.currentTimeMillis() - savedAt !in 0 until LINEUP_LIFETIME_MS
    }

    @Serializable
    private data class Meta(val version: Int, val savedAt: Long, val countries: List<String>)

    private data class Key(val server: LisyServer, val country: String)

    private val root = File(context.cacheDir, "lisyx_tv")
    private val json = Json { ignoreUnknownKeys = true }
    private val channelList = ListSerializer(LiveTvChannel.serializer())
    private val mutex = Mutex()
    private var lineup: Pair<Key, Lineup>? = null
    private var guide: Triple<Key, Long, Map<String, List<LiveTvProgram>>>? = null

    init {
        // The first cache kept the whole lineup in one file.
        File(root, "").listFiles { file -> file.isFile && file.name.endsWith(".json") }?.forEach { it.delete() }
    }

    /** The channels of [country] (every country when empty): from memory, else disk, else the portal. */
    suspend fun lineup(server: LisyServer, country: String, portal: LisyPortal): Lineup = mutex.withLock {
        val key = Key(server, country)
        lineup?.takeIf { it.first == key }?.let { return@withLock it.second }
        val stored = read(server, country) ?: run {
            store(server, fetch(portal))
            checkNotNull(read(server, country))
        }
        lineup = key to stored
        stored
    }

    /** Downloads the lineup again when the stored one is older than six hours; true when it changed. */
    suspend fun refreshIfStale(server: LisyServer, portal: LisyPortal): Boolean {
        val meta = meta(server)
        if (meta != null && System.currentTimeMillis() - meta.savedAt in 0 until LINEUP_LIFETIME_MS) return false
        val channels = fetch(portal)
        mutex.withLock {
            store(server, channels)
            lineup = null
            guide = null
        }
        return true
    }

    /** The next three hours of programmes for [channels], kept fifteen minutes, and on disk for the next visit. */
    suspend fun guide(server: LisyServer, country: String, channels: List<LiveTvChannel>, portal: LisyPortal): Map<String, List<LiveTvProgram>> {
        val key = Key(server, country)
        guide?.takeIf { it.first == key && System.currentTimeMillis() - it.second < GUIDE_LIFETIME_MS }?.let { return it.third }
        val ids = channels.flatMapTo(HashSet()) { channel -> channel.variants.map { it.entry.id } }
        // The portal answers for every channel: keep only those of the country shown.
        val raw = portal.liveGuide()
        val programmes = raw.filterKeys { it in ids }
        // Portals sometimes answer with an empty guide: never keep that one.
        check(programmes.isNotEmpty()) { "Empty programme guide" }
        val now = System.currentTimeMillis()
        guide = Triple(key, now, programmes)
        writeGuide(server, country, StoredGuide(now, programmes))
        return programmes
    }

    /** The last guide of [country], from memory or disk, while it still covers the coming hours. */
    suspend fun cachedGuide(server: LisyServer, country: String): Map<String, List<LiveTvProgram>>? {
        val key = Key(server, country)
        guide?.takeIf { it.first == key }?.let { return it.third }
        val stored = readGuide(server, country)?.takeIf { it.programmes.isNotEmpty() } ?: return null
        if (System.currentTimeMillis() - stored.savedAt !in 0 until 3 * 3600_000L) return null
        guide = Triple(key, stored.savedAt, stored.programmes)
        return stored.programmes
    }

    @Serializable
    private data class StoredGuide(val savedAt: Long, val programmes: Map<String, List<LiveTvProgram>>)

    private fun guideFile(server: LisyServer, country: String) = File(directory(server), "g_${hash(country)}.json")

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun readGuide(server: LisyServer, country: String): StoredGuide? = withContext(Dispatchers.IO) {
        runCatching { guideFile(server, country).inputStream().use { json.decodeFromStream<StoredGuide>(it) } }.getOrNull()
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun writeGuide(server: LisyServer, country: String, value: StoredGuide) = withContext(Dispatchers.IO) {
        runCatching {
            val file = guideFile(server, country)
            if (file.parentFile?.isDirectory == true) {
                file.outputStream().buffered().use { json.encodeToStream(StoredGuide.serializer(), value, it) }
            }
        }
        Unit
    }

    private suspend fun fetch(portal: LisyPortal): List<LiveTvChannel> =
        portal.liveChannels(includeProtected = false).filterNot { it.requiresParentalPin }

    private fun directory(server: LisyServer) = File(root, hash("${server.url.trimEnd('/')}|${server.mac.uppercase()}"))

    private fun countryFile(server: LisyServer, country: String?) =
        File(directory(server), "c_${hash(country ?: NO_COUNTRY)}.json")

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun meta(server: LisyServer): Meta? = withContext(Dispatchers.IO) {
        runCatching { File(directory(server), "meta.json").inputStream().use { json.decodeFromStream<Meta>(it) } }
            .getOrNull()?.takeIf { it.version == VERSION }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun read(server: LisyServer, country: String): Lineup? {
        val meta = meta(server) ?: return null
        return withContext(Dispatchers.IO) {
            val countries: List<String?> = if (country.isEmpty()) meta.countries + listOf(null) else listOf(country)
            val channels = countries.flatMap { name ->
                val file = countryFile(server, name)
                if (!file.isFile) emptyList()
                else runCatching { file.inputStream().use { json.decodeFromStream(channelList, it) } }.getOrNull()
                    ?: return@withContext null
            }
            Lineup(meta.countries, channels, meta.savedAt)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun store(server: LisyServer, channels: List<LiveTvChannel>) = withContext(Dispatchers.IO) {
        val directory = directory(server)
        // Only the current server's lineup is kept: drop those of servers used before.
        root.listFiles { file -> file.isDirectory }?.forEach { it.deleteRecursively() }
        directory.mkdirs()
        val byCountry = channels.groupBy { it.country }
        for ((country, list) in byCountry) {
            countryFile(server, country).outputStream().buffered().use { json.encodeToStream(channelList, list, it) }
        }
        val countries = byCountry.keys.filterNotNull().sorted()
        // The meta file goes last: a lineup is only read once every country file is written.
        File(directory, "meta.json").outputStream().use {
            json.encodeToStream(Meta.serializer(), Meta(VERSION, System.currentTimeMillis(), countries), it)
        }
    }

    private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(24)

    private companion object {
        // 2: channel numbers and merged namesakes; older lineups are downloaded again.
        const val VERSION = 2
        const val NO_COUNTRY = "\u0000none"
        const val LINEUP_LIFETIME_MS = 6 * 3600_000L
        const val GUIDE_LIFETIME_MS = 15 * 60_000L
    }
}
