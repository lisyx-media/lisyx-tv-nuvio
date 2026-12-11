package com.nuvio.tv.lisyx

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.app.features.lisy.LisyServer
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

enum class LisyxPortalField { Name, Url, Mac }

/** The IPTV (Stalker) portal of the active profile, as Lisyx Desktop stores it per profile. */
@Singleton
class LisyxPortalStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
) {
    private val nameKey = stringPreferencesKey("portal_name")
    private val urlKey = stringPreferencesKey("portal_url")
    private val macKey = stringPreferencesKey("portal_mac")
    private val favoritesKey = stringSetPreferencesKey("tv_favorites")
    private val countryKey = stringPreferencesKey("tv_country")
    private val streamsKey = stringSetPreferencesKey("tv_streams")

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    @OptIn(ExperimentalCoroutinesApi::class)
    val server: Flow<LisyServer?> = profileManager.activeProfileId.flatMapLatest { profile ->
        factory.get(profile, FEATURE).data.map { prefs ->
            val name = prefs[nameKey].orEmpty()
            val url = prefs[urlKey].orEmpty()
            val mac = prefs[macKey].orEmpty()
            LisyServer(name, url, mac).takeIf { validate(name, url, mac) == null }
        }
    }.distinctUntilChanged()

    /** Favourite channel ids of the TV tab. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val favorites: Flow<Set<String>> = profileManager.activeProfileId.flatMapLatest { profile ->
        factory.get(profile, FEATURE).data.map { it[favoritesKey].orEmpty() }
    }.distinctUntilChanged()

    /** The TV tab's country filter: France until changed, empty for every country. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val country: Flow<String> = profileManager.activeProfileId.flatMapLatest { profile ->
        factory.get(profile, FEATURE).data.map { it[countryKey] ?: DEFAULT_COUNTRY }
    }.distinctUntilChanged()

    /** The feed chosen for each channel that has several (quality or language), by feed id. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val streams: Flow<Set<String>> = profileManager.activeProfileId.flatMapLatest { profile ->
        factory.get(profile, FEATURE).data.map { it[streamsKey].orEmpty() }
    }.distinctUntilChanged()

    /** Chooses [feedId] for a channel whose feeds are [feedIds]; null goes back to automatic. */
    suspend fun setStream(feedIds: Set<String>, feedId: String?) {
        store().edit {
            val others = it[streamsKey].orEmpty() - feedIds
            it[streamsKey] = if (feedId == null) others else others + feedId
        }
    }

    suspend fun toggleFavorite(channelId: String) {
        store().edit {
            val current = it[favoritesKey].orEmpty()
            it[favoritesKey] = if (channelId in current) current - channelId else current + channelId
        }
    }

    suspend fun setCountry(country: String) {
        store().edit { it[countryKey] = country }
    }

    /** Saves the portal, or returns the first field that is not valid. */
    suspend fun save(name: String, url: String, mac: String): LisyxPortalField? {
        validate(name, url, mac)?.let { return it }
        store().edit {
            it[nameKey] = name.trim()
            it[urlKey] = url.trim()
            it[macKey] = mac.trim().replace('-', ':').uppercase()
        }
        return null
    }

    suspend fun clear() {
        store().edit {
            it.remove(nameKey)
            it.remove(urlKey)
            it.remove(macKey)
        }
    }

    companion object {
        private const val FEATURE = "lisyx_portal"
        const val DEFAULT_COUNTRY = "France"
        private val macPattern = Regex("(?i)[0-9a-f]{2}([:-][0-9a-f]{2}){5}")

        fun validate(name: String, url: String, mac: String): LisyxPortalField? {
            if (name.isBlank()) return LisyxPortalField.Name
            val address = url.trim()
            val uri = runCatching { URI(address) }.getOrNull()
            if (uri == null || uri.scheme?.lowercase() !in setOf("http", "https") || uri.host.isNullOrBlank() ||
                address.any(Char::isWhitespace)
            ) return LisyxPortalField.Url
            if (!macPattern.matches(mac.trim())) return LisyxPortalField.Mac
            return null
        }
    }
}
