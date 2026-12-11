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
