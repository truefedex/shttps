package com.phlox.simpleserver.screens.domain

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phlox.simpleserver.ddns.DdnsError
import com.phlox.simpleserver.ddns.DdnsProvider
import com.phlox.simpleserver.ddns.DdnsStatus
import com.phlox.simpleserver.ddns.DomainNameSettings
import com.phlox.simpleserver.ddns.ExternalHost
import com.phlox.simpleserver.shttps_desktop.generated.resources.*
import com.phlox.simpleserver.mdns.LanNameStatus
import com.phlox.simpleserver.upnp.PortMappingStatus
import org.jetbrains.compose.resources.stringResource
import java.text.DateFormat
import java.util.Date

/**
 * The name this server has on the internet. Everything about access from outside is kept here, off
 * the home screen, because most people only ever use the server in their own network.
 */
@Composable
fun DomainNameScreen(
    viewModel: DomainNameViewModel,
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.uiState
    val ddnsStatus by viewModel.ddnsStatus.collectAsState()
    val portMappingStatus by viewModel.portMappingStatus.collectAsState()
    val lanNameStatus by viewModel.lanNameStatus.collectAsState()

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onNavigateBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(Res.string.cd_back),
                        tint = MaterialTheme.colors.onBackground
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(Res.string.domain_name),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.onBackground,
                    modifier = Modifier.weight(1f)
                )
            }

            Hint(stringResource(Res.string.domain_name_intro))

            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val hostProblem = when (uiState.problem) {
                        DomainNameSettings.Problem.INVALID_HOST -> stringResource(Res.string.domain_name_invalid)
                        DomainNameSettings.Problem.HOST_NOT_FOR_PROVIDER ->
                            stringResource(Res.string.ddns_error_bad_host)
                        else -> null
                    }
                    Field(uiState.host, stringResource(Res.string.domain_name), hostProblem,
                        placeholder = stringResource(Res.string.domain_name_hint)
                    ) { viewModel.edit { copy(host = it) } }
                    Hint(stringResource(Res.string.domain_name_description))
                    Field(
                        uiState.externalPort, stringResource(Res.string.external_port),
                        if (uiState.problem == DomainNameSettings.Problem.INVALID_PORT)
                            stringResource(Res.string.port_out_of_range) else null,
                        placeholder = viewModel.serverPort.toString(),
                        keyboardType = KeyboardType.Number
                    ) { viewModel.edit { copy(externalPort = it) } }
                    Hint(stringResource(Res.string.external_port_description))
                    LabeledCheckbox(uiState.upnpEnabled, stringResource(Res.string.upnp_enable)) {
                        viewModel.edit { copy(upnpEnabled = it) }
                    }
                    Hint(stringResource(Res.string.upnp_enable_description))
                    if (uiState.upnpEnabled && uiState.saved) PortMappingBlock(portMappingStatus)
                }
            }

            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(
                        uiState.lanName, stringResource(Res.string.lan_name),
                        if (uiState.problem == DomainNameSettings.Problem.INVALID_LAN_NAME)
                            stringResource(Res.string.lan_name_invalid) else null,
                        placeholder = stringResource(Res.string.lan_name_hint)
                    ) { viewModel.edit { copy(lanName = it) } }
                    Hint(stringResource(Res.string.lan_name_description))
                    if (uiState.lanName.isNotEmpty() && uiState.saved) {
                        LanNameBlock(lanNameStatus, uiState.lanName, viewModel.lanUrl)
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabeledCheckbox(uiState.ddnsEnabled, stringResource(Res.string.ddns_enable)) {
                        viewModel.edit { copy(ddnsEnabled = it) }
                    }
                    Hint(stringResource(Res.string.ddns_enable_description))
                    if (uiState.ddnsEnabled) {
                        ProviderFields(uiState, viewModel)
                        if (uiState.saved) StatusBlock(ddnsStatus, viewModel::updateNow)
                    }
                }
            }

            if (uiState.host.isNotBlank() || uiState.upnpEnabled) {
                Card(modifier = Modifier.fillMaxWidth(), elevation = 4.dp) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(Res.string.external_access_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colors.secondaryVariant
                        )
                        if (!uiState.upnpEnabled) Text(stringResource(Res.string.external_access_port_forwarding))
                        Text(stringResource(Res.string.external_access_testing))
                        viewModel.warnings(uiState).forEach {
                            Text(warningText(it), color = MaterialTheme.colors.error)
                        }
                        if (viewModel.isExternalAddressRejected(uiState, portMappingStatus)) {
                            Text(
                                stringResource(Res.string.external_warning_address_rejected),
                                color = MaterialTheme.colors.error
                            )
                        }
                        viewModel.hostForPort80(uiState)?.let {
                            Text(stringResource(Res.string.external_advice_port_80, it, viewModel.serverPort))
                        }
                        if (viewModel.isHostVerificationRecommended(uiState)) {
                            Text(stringResource(Res.string.external_advice_host_verification))
                        }
                    }
                }
            }

            Button(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    //what comes next is worth staying for: whether the provider, the router and the
                    //other devices agree
                    if (viewModel.save() && !uiState.ddnsEnabled && !uiState.upnpEnabled &&
                        uiState.lanName.isEmpty()) onNavigateBack()
                }
            ) {
                Icon(Icons.Default.Save, contentDescription = null, tint = MaterialTheme.colors.onPrimary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(Res.string.save))
            }
        }
    }
}

@Composable
private fun LabeledCheckbox(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Spacer(modifier = Modifier.width(8.dp))
        Text(label, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun PortMappingBlock(status: PortMappingStatus?) {
    if (status == null) {
        Hint(stringResource(Res.string.upnp_status_not_running))
        return
    }
    val port = status.port.toString()
    val address = status.externalAddress
    val text = when (status.state) {
        PortMappingStatus.State.CHECKING -> stringResource(Res.string.ddns_status_checking)
        PortMappingStatus.State.OPEN ->
            if (address == null) stringResource(Res.string.upnp_status_open, port)
            else stringResource(Res.string.upnp_status_open_address, port, address)
        PortMappingStatus.State.NO_PUBLIC_ADDRESS ->
            stringResource(Res.string.upnp_status_no_public_address, port)
        PortMappingStatus.State.ROUTER_OFFLINE -> stringResource(Res.string.upnp_status_router_offline, port)
        PortMappingStatus.State.NO_ROUTER -> stringResource(Res.string.upnp_status_no_router)
        PortMappingStatus.State.PORT_TAKEN -> stringResource(Res.string.upnp_status_port_taken, port)
        PortMappingStatus.State.REFUSED -> stringResource(Res.string.upnp_status_refused, port)
    }
    Text(text, color = if (status.isProblem) MaterialTheme.colors.error else MaterialTheme.colors.onSurface)
}

@Composable
private fun LanNameBlock(status: LanNameStatus?, name: String, url: String?) {
    val text = when (status) {
        null -> stringResource(Res.string.lan_name_status_not_running)
        LanNameStatus.CHECKING -> stringResource(Res.string.ddns_status_checking)
        LanNameStatus.ACTIVE -> stringResource(Res.string.lan_name_status_active, url ?: name)
        LanNameStatus.NAME_TAKEN -> stringResource(Res.string.lan_name_status_taken, name)
        LanNameStatus.NO_NETWORK -> stringResource(Res.string.lan_name_status_no_network)
        LanNameStatus.FAILED -> stringResource(Res.string.lan_name_status_failed)
    }
    if (status == null) Hint(text)
    else Text(text, color = if (status.isProblem) MaterialTheme.colors.error else MaterialTheme.colors.onSurface)
}

@Composable
private fun ProviderFields(uiState: DomainNameState, viewModel: DomainNameViewModel) {
    var expanded by remember { mutableStateOf(false) }
    val provider = uiState.provider
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(Res.string.ddns_provider))
        Spacer(modifier = Modifier.width(8.dp))
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(providerName(provider), color = MaterialTheme.colors.onSurface)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colors.onSurface)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DdnsProvider.entries.forEach {
                    DropdownMenuItem(onClick = {
                        expanded = false
                        viewModel.edit { copy(provider = it) }
                    }) { Text(providerName(it)) }
                }
            }
        }
    }
    if (provider.needsServer()) {
        Field(uiState.server, stringResource(Res.string.ddns_server), null) {
            viewModel.edit { copy(server = it) }
        }
    }
    if (provider.needsUsername) {
        Field(uiState.username, stringResource(Res.string.username), null) {
            viewModel.edit { copy(username = it) }
        }
    }
    if (provider.needsSecret()) {
        val label = if (provider.secretIsToken()) Res.string.ddns_token else Res.string.password
        Field(uiState.secret, stringResource(label), null, hidden = true) {
            viewModel.edit { copy(secret = it) }
        }
    }
    if (provider == DdnsProvider.CLOUDFLARE) Hint(stringResource(Res.string.ddns_cloudflare_description))
    if (provider.needsUrl()) {
        Field(uiState.url, stringResource(Res.string.ddns_url), null) {
            viewModel.edit { copy(url = it) }
        }
        Hint(stringResource(Res.string.ddns_url_description))
    }
    if (uiState.problem == DomainNameSettings.Problem.INCOMPLETE) {
        Text(
            stringResource(Res.string.ddns_error_bad_settings),
            color = MaterialTheme.colors.error, fontSize = 12.sp
        )
    }
}

@Composable
private fun StatusBlock(status: DdnsStatus?, onUpdateNow: () -> Unit) {
    if (status == null) {
        Hint(stringResource(Res.string.ddns_status_not_running))
        return
    }
    val address = status.address
    if (address != null) {
        val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(status.updatedAt))
        Text(stringResource(Res.string.ddns_status_address, address, time))
    }
    val error = status.error
    if (status.busy) {
        Text(stringResource(Res.string.ddns_status_checking))
    } else if (error != null) {
        Text(ddnsErrorText(error), color = MaterialTheme.colors.error)
    }
    Button(onClick = onUpdateNow, enabled = !status.busy) {
        Text(stringResource(Res.string.ddns_update_now))
    }
}

@Composable
private fun Field(
    value: String,
    label: String,
    error: String?,
    placeholder: String? = null,
    hidden: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = error != null,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        visualTransformation = if (hidden) PasswordVisualTransformation()
            else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType)
    )
    if (error != null) {
        Text(error, color = MaterialTheme.colors.error, fontSize = 12.sp)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f))
}

@Composable
private fun providerName(provider: DdnsProvider): String = when (provider) {
    DdnsProvider.DUCKDNS -> "DuckDNS"
    DdnsProvider.NOIP -> "No-IP"
    DdnsProvider.DYN -> "Dyn"
    DdnsProvider.DESEC -> "deSEC"
    DdnsProvider.CLOUDFLARE -> "Cloudflare"
    DdnsProvider.DYNDNS2 -> stringResource(Res.string.ddns_provider_other)
    DdnsProvider.CUSTOM_URL -> stringResource(Res.string.ddns_provider_custom_url)
}

@Composable
private fun warningText(warning: ExternalHost.Warning): String = stringResource(when (warning) {
    ExternalHost.Warning.NO_AUTHENTICATION -> Res.string.external_warning_no_authentication
    ExternalHost.Warning.NO_TLS -> Res.string.external_warning_no_tls
    ExternalHost.Warning.SELF_SIGNED_CERTIFICATE -> Res.string.external_warning_self_signed_certificate
})

@Composable
private fun ddnsErrorText(error: DdnsError): String = stringResource(when (error) {
    DdnsError.BAD_HOST -> Res.string.ddns_error_bad_host
    DdnsError.BAD_SETTINGS -> Res.string.ddns_error_bad_settings
    DdnsError.BAD_AUTH -> Res.string.ddns_error_bad_auth
    DdnsError.UNKNOWN_HOST -> Res.string.ddns_error_unknown_host
    DdnsError.SEVERAL_ADDRESSES -> Res.string.ddns_error_several_addresses
    DdnsError.REJECTED -> Res.string.ddns_error_rejected
    DdnsError.BLOCKED -> Res.string.ddns_error_blocked
    DdnsError.PAID_FEATURE -> Res.string.ddns_error_paid_feature
    DdnsError.PROVIDER_FAILURE -> Res.string.ddns_error_provider_failure
    DdnsError.RATE_LIMITED -> Res.string.ddns_error_rate_limited
    DdnsError.UNEXPECTED_ANSWER -> Res.string.ddns_error_unexpected_answer
    DdnsError.NO_CONNECTION -> Res.string.ddns_error_no_connection
    DdnsError.WAITING_FOR_WIFI -> Res.string.ddns_error_waiting_for_wifi
})
