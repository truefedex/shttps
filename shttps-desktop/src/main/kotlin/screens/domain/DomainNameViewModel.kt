package com.phlox.simpleserver.screens.domain

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import com.phlox.simpleserver.SHTTPSConfig
import com.phlox.simpleserver.ddns.DdnsProvider
import com.phlox.simpleserver.ddns.DdnsStatus
import com.phlox.simpleserver.ddns.DomainNameSettings
import com.phlox.simpleserver.ddns.ExternalHost
import com.phlox.simpleserver.ddns.HostVerification
import com.phlox.simpleserver.mdns.LanName
import com.phlox.simpleserver.mdns.LanNameStatus
import com.phlox.simpleserver.upnp.PortMappingStatus
import kotlinx.coroutines.flow.StateFlow

data class DomainNameState(
    val host: String = "",
    val externalPort: String = "",
    val upnpEnabled: Boolean = false,
    val lanName: String = "",
    val ddnsEnabled: Boolean = false,
    val provider: DdnsProvider = DdnsProvider.DUCKDNS,
    val server: String = "",
    val username: String = "",
    val secret: String = "",
    val url: String = "",
    //set by an attempt to save, cleared by the next edit
    val problem: DomainNameSettings.Problem? = null,
    //nothing has been edited since the fields were loaded or stored
    val saved: Boolean = true,
)

class DomainNameViewModel(
    private val config: SHTTPSConfig,
    val ddnsStatus: StateFlow<DdnsStatus?>,
    val portMappingStatus: StateFlow<PortMappingStatus?>,
    val lanNameStatus: StateFlow<LanNameStatus?>,
    private val onSettingsChanged: (Set<DomainNameSettings.Change>) -> Unit,
    private val onUpdateNow: () -> Unit,
) : ViewModel() {
    private val _uiState = mutableStateOf(load())
    val uiState: State<DomainNameState> = _uiState

    val serverPort: Int get() = config.port

    val lanUrl: String? get() = LanName.getUrl(config)

    //none of this can change while the screen is open
    private val generalWarnings: Set<ExternalHost.Warning> = ExternalHost.getWarnings(config)

    /** What to warn about for the name in the field right now; nothing while there is no way in. */
    fun warnings(state: DomainNameState): Set<ExternalHost.Warning> =
        if (state.host.isBlank() && !state.upnpEnabled) emptySet() else generalWarnings

    fun isHostVerificationRecommended(state: DomainNameState): Boolean =
        HostVerification.isRecommended(config, state.toSettings().normalizedHost)

    /** @return the name to be opened with http, or null if port 80 is nothing to talk about */
    fun hostForPort80(state: DomainNameState): String? =
        state.toSettings().run { if (isPort80Advised(config)) normalizedHost else null }

    fun isExternalAddressRejected(state: DomainNameState, portMapping: PortMappingStatus?): Boolean =
        state.host.isBlank() && state.upnpEnabled &&
                HostVerification.isExternalAddressRejected(config, portMapping?.externalAddress)

    fun edit(change: DomainNameState.() -> DomainNameState) {
        _uiState.value = _uiState.value.change().copy(problem = null, saved = false)
    }

    /** @return true if the settings were acceptable and are stored now */
    fun save(): Boolean {
        val settings = _uiState.value.toSettings()
        val problem = settings.check()
        if (problem != null) {
            _uiState.value = _uiState.value.copy(problem = problem)
            return false
        }
        val changes = settings.save(config)
        if (changes.isNotEmpty()) onSettingsChanged(changes)
        _uiState.value = load()//the name may have been tidied up
        return true
    }

    fun updateNow() = onUpdateNow()

    private fun load(): DomainNameState {
        val settings = DomainNameSettings.load(config)
        return DomainNameState(
            host = settings.host,
            externalPort = settings.externalPort,
            upnpEnabled = settings.upnpEnabled,
            lanName = settings.lanName,
            ddnsEnabled = settings.ddnsEnabled,
            provider = settings.provider,
            server = settings.server,
            username = settings.username,
            secret = settings.secret,
            url = settings.url,
        )
    }

    private fun DomainNameState.toSettings(): DomainNameSettings {
        val state = this
        //the fields this screen does not show keep their stored values
        return DomainNameSettings.load(config).apply {
            host = state.host
            externalPort = state.externalPort
            upnpEnabled = state.upnpEnabled
            lanName = state.lanName
            ddnsEnabled = state.ddnsEnabled
            provider = state.provider
            server = state.server
            username = state.username
            secret = state.secret
            url = state.url
        }
    }
}
