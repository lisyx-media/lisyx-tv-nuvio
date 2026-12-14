package com.nuvio.tv.lisyx

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.features.lisy.LisyServer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class IptvSettingsState(
    val loaded: Boolean = false,
    val configured: Boolean = false,
    val name: String = "",
    val url: String = "",
    val mac: String = "",
    val saving: Boolean = false,
    val invalidField: LisyxPortalField? = null,
    val status: IptvStatus? = null,
    /** The subscription end, formatted for display; null while unknown. */
    val expiry: String? = null,
    val expiryLoading: Boolean = false,
)

enum class IptvStatus { Connected, Unreachable, Removed }

@HiltViewModel
class IptvSettingsViewModel @Inject constructor(
    private val store: LisyxPortalStore,
) : ViewModel() {
    private val mutableState = MutableStateFlow(IptvSettingsState())
    val state: StateFlow<IptvSettingsState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            val server = store.server.first()
            mutableState.update {
                it.copy(
                    loaded = true,
                    configured = server != null,
                    name = server?.name ?: "Lisyx",
                    url = server?.url.orEmpty(),
                    mac = server?.mac.orEmpty(),
                )
            }
            server?.let { loadExpiry(it) }
        }
    }

    private fun loadExpiry(server: LisyServer) {
        mutableState.update { it.copy(expiryLoading = true, expiry = null) }
        viewModelScope.launch {
            val raw = try {
                LisyxPortals.portal(server).accountExpiry()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            }
            mutableState.update { it.copy(expiryLoading = false, expiry = raw?.let(::formatExpiry)) }
        }
    }

    fun setName(value: String) = mutableState.update { it.copy(name = value, invalidField = null, status = null) }
    fun setUrl(value: String) = mutableState.update { it.copy(url = value, invalidField = null, status = null) }
    fun setMac(value: String) = mutableState.update { it.copy(mac = value, invalidField = null, status = null) }

    /** Saves the portal, then checks that it answers with these credentials. */
    fun save() {
        val current = mutableState.value
        if (current.saving) return
        mutableState.update { it.copy(saving = true, invalidField = null, status = null) }
        viewModelScope.launch {
            val invalid = store.save(current.name, current.url, current.mac)
            if (invalid != null) {
                mutableState.update { it.copy(saving = false, invalidField = invalid) }
                return@launch
            }
            val server = store.server.first() ?: LisyServer(current.name, current.url, current.mac)
            val reachable = try {
                LisyxPortals.portal(server).connect()
                true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                false
            }
            mutableState.update {
                it.copy(
                    saving = false,
                    configured = true,
                    mac = server.mac,
                    status = if (reachable) IptvStatus.Connected else IptvStatus.Unreachable,
                )
            }
            if (reachable) loadExpiry(server)
        }
    }

    /** Drops a server that was being added and never saved. */
    fun reset() = mutableState.update { IptvSettingsState(loaded = true, name = "Lisyx") }

    fun remove() {
        viewModelScope.launch {
            store.clear()
            mutableState.update {
                IptvSettingsState(loaded = true, name = "Lisyx", status = IptvStatus.Removed)
            }
        }
    }
}

/** "January 5, 2027, 12:39 pm" or "2027-01-05 12:39:00" becomes "5 janvier 2027" in the app's language. */
internal fun formatExpiry(raw: String): String {
    val patterns = listOf("MMMM d, yyyy, h:mm a", "MMMM d, yyyy h:mm a", "MMMM d, yyyy", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")
    for (pattern in patterns) {
        val parser = java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { isLenient = false }
        val date = runCatching { parser.parse(raw.trim()) }.getOrNull() ?: continue
        return java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, java.util.Locale.getDefault()).format(date)
    }
    return raw.trim()
}
