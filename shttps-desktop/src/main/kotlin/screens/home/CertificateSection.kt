package com.phlox.simpleserver.screens.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.Checkbox
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.RadioButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phlox.server.SHTTPSConfigImpl
import com.phlox.simpleserver.SHTTPSConfig
import com.phlox.simpleserver.acme.AcmeError
import com.phlox.simpleserver.acme.AcmeSettings
import com.phlox.simpleserver.acme.AcmeStatus
import com.phlox.simpleserver.acme.AcmeValidation
import com.phlox.simpleserver.shttps_desktop.generated.resources.*
import com.phlox.simpleserver.tls.ServerKeyStore
import com.phlox.simpleserver.utils.openUrlInBrowser
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.text.DateFormat
import java.util.Date

/** Lists the documents of Let's Encrypt; the address of the terms themselves changes with every version. */
private const val LETS_ENCRYPT_TERMS_URL = "https://letsencrypt.org/repository/"

/** Where the certificate of the server comes from, and how it is doing. */
@Composable
internal fun CertificateSection(
    uiState: HomeState,
    certificate: CertificateInfo?,
    acmeStatus: AcmeStatus?,
    /** As stored; null while they are being read. */
    acmeSettings: AcmeSettings?,
    config: SHTTPSConfig,
    onChooseFile: () -> Unit,
    onUseSelfSigned: () -> Unit,
    onUseLetsEncrypt: () -> Unit,
    /** With what has to be stored before, or null if nothing has been changed. */
    onRequestCertificate: (AcmeSettings?) -> Unit,
    onOpenDomainName: () -> Unit,
    onSave: () -> Unit,
    onGenerateNew: () -> Unit,
) {
    val fromFile = uiState.tlsCertPath != null
    val letsEncrypt = !fromFile && uiState.acmeEnabled
    Column {
        Text(stringResource(Res.string.certificate_source), modifier = Modifier.padding(top = 4.dp))
        Source(!fromFile && !letsEncrypt, stringResource(Res.string.certificate_source_self_signed), onUseSelfSigned)
        Source(letsEncrypt, stringResource(Res.string.certificate_source_lets_encrypt), onUseLetsEncrypt)
        //there is nothing to select before a file has been chosen
        Source(fromFile, stringResource(Res.string.certificate_source_file)) { if (!fromFile) onChooseFile() }

        if (fromFile) FileBlock(uiState.tlsCertPath.orEmpty(), certificate, onChooseFile)
        if (letsEncrypt && acmeSettings != null) {
            LetsEncryptBlock(
                uiState, certificate, acmeStatus, acmeSettings, config, onRequestCertificate, onOpenDomainName
            )
        }

        if (certificate == null) return@Column
        SelectionContainer {
            Text(
                modifier = Modifier.padding(top = 8.dp),
                text = stringResource(Res.string.certificate_info, certificate.fingerprint, certificate.validUntil),
                fontSize = 12.sp
            )
        }
        val selfSigned = certificate.source == ServerKeyStore.Source.SELF_SIGNED
        //with Let's Encrypt it is being taken care of
        if (certificate.missingDomainName != null && !letsEncrypt) {
            Problem(
                stringResource(
                    if (selfSigned) Res.string.generated_certificate_lacks_domain_name
                    else Res.string.installed_certificate_lacks_domain_name,
                    certificate.missingDomainName
                )
            )
        }
        PlainButton(stringResource(Res.string.save_certificate), onClick = onSave)
        if (selfSigned && !letsEncrypt) {
            PlainButton(stringResource(Res.string.generate_new_certificate), onClick = onGenerateNew)
        }
    }
}

@Composable
private fun Source(selected: Boolean, label: String, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(label)
    }
}

@Composable
private fun FileBlock(path: String, certificate: CertificateInfo?, onChooseFile: () -> Unit) {
    Button(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), onClick = onChooseFile) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text(stringResource(Res.string.tls_certificate_file), fontWeight = FontWeight.Bold)
                Text(path, fontWeight = FontWeight.Light)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                Icons.Default.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colors.onPrimary,
                modifier = Modifier.width(32.dp).height(32.dp)
            )
        }
    }
    if (File(path).name == SHTTPSConfigImpl.IMPORTED_TLS_CERT_FILE_NAME) {
        Hint(stringResource(Res.string.certificate_file_is_copy))
    }
    //the file may have been moved since
    if (certificate != null && certificate.source != ServerKeyStore.Source.INSTALLED) {
        Problem(stringResource(Res.string.certificate_file_unusable))
    }
}

@Composable
private fun LetsEncryptBlock(
    uiState: HomeState,
    certificate: CertificateInfo?,
    status: AcmeStatus?,
    saved: AcmeSettings,
    config: SHTTPSConfig,
    onRequest: (AcmeSettings?) -> Unit,
    onOpenDomainName: () -> Unit,
) {
    var validation by remember(saved, config) { mutableStateOf(saved.validation) }
    var alias by remember(saved, config) { mutableStateOf(saved.alias) }
    var token by remember(saved, config) { mutableStateOf(saved.aliasToken) }
    val edited = AcmeSettings().also {
        it.validation = validation
        it.alias = alias
        it.aliasToken = token
    }
    val problem = edited.check(config)
    if (problem == AcmeSettings.Problem.NO_DOMAIN_NAME) {
        Problem(stringResource(Res.string.acme_needs_domain_name))
        PlainButton(stringResource(Res.string.acme_open_domain_name), onClick = onOpenDomainName)
    } else {
        val accepted = uiState.acmeTermsAccepted
        if (!accepted) Hint(stringResource(Res.string.acme_introduction, config.externalHost))
        Text(stringResource(Res.string.acme_validation, config.externalHost), modifier = Modifier.padding(top = 8.dp))
        for (way in AcmeValidation.entries) {
            Source(way == validation, stringResource(way.label())) { validation = way }
        }
        when (validation) {
            AcmeValidation.DNS -> if (problem == null) {
                Hint(stringResource(Res.string.acme_validation_dns_hint, AcmeSettings.getServiceName(config).orEmpty()))
            } else {
                Problem(stringResource(Res.string.acme_validation_dns_problem))
                PlainButton(stringResource(Res.string.acme_open_domain_name), onClick = onOpenDomainName)
            }

            AcmeValidation.PORT_443 -> {
                Hint(stringResource(Res.string.acme_validation_port_hint, config.externalHost, config.port))
                val externalPort = if (config.externalPort > 0) config.externalPort else config.port
                if (externalPort != 443) Problem(stringResource(Res.string.acme_validation_port_warning, externalPort))
            }

            AcmeValidation.CNAME -> CnameBlock(
                alias, { alias = it }, token, { token = it },
                AcmeSettings.getRecordName(config),
                edited.recordValue.takeIf { problem != AcmeSettings.Problem.BAD_ALIAS },
                config.externalHost
            )
        }
        val changed = edited.isChangedFrom(saved)
        if (!accepted) {
            Consent(problem == null) { onRequest(edited) }
        } else if (changed) {
            Button(onClick = { onRequest(edited) }, enabled = problem == null) {
                Text(stringResource(Res.string.acme_apply))
            }
        } else if (problem == null) {
            StatusBlock(status, validation, config.externalHost) { onRequest(null) }
        }
    }
    if (certificate?.source == ServerKeyStore.Source.SELF_SIGNED) {
        Hint(stringResource(Res.string.acme_self_signed_meanwhile))
    }
}

private fun AcmeValidation.label(): StringResource = when (this) {
    AcmeValidation.DNS -> Res.string.acme_validation_dns
    AcmeValidation.PORT_443 -> Res.string.acme_validation_port
    AcmeValidation.CNAME -> Res.string.acme_validation_cname
}

@Composable
private fun CnameBlock(
    alias: String,
    onAliasChange: (String) -> Unit,
    token: String,
    onTokenChange: (String) -> Unit,
    recordName: String,
    /** Null as long as there is no usable name. */
    recordValue: String?,
    host: String,
) {
    Hint(stringResource(Res.string.acme_validation_cname_hint))
    OutlinedTextField(
        value = alias, onValueChange = onAliasChange, singleLine = true,
        label = { Text(stringResource(Res.string.acme_alias)) },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
    OutlinedTextField(
        value = token, onValueChange = onTokenChange, singleLine = true,
        label = { Text(stringResource(Res.string.acme_alias_token)) },
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    )
    if (recordValue == null) {
        if (alias.isNotBlank()) Problem(stringResource(Res.string.acme_alias_problem, host))
        return
    }
    SelectionContainer {
        Text(
            stringResource(Res.string.acme_cname_record, recordName, recordValue),
            modifier = Modifier.padding(top = 8.dp)
        )
    }
    PlainButton(stringResource(Res.string.acme_copy_value)) { copyToClipboard(recordValue) }
}

private fun copyToClipboard(text: String) {
    try {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    } catch (_: IllegalStateException) {
        //another application is using it; the text can still be selected
    }
}

@Composable
private fun Consent(possible: Boolean, onRequest: () -> Unit) {
    var agreed by remember { mutableStateOf(false) }
    Hint(stringResource(Res.string.acme_public_name))
    Row(
        modifier = Modifier.fillMaxWidth().clickable { agreed = !agreed },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = agreed, onCheckedChange = { agreed = it })
        Spacer(modifier = Modifier.width(8.dp))
        Text(stringResource(Res.string.acme_accept_terms))
    }
    PlainButton(stringResource(Res.string.acme_show_terms)) { openUrlInBrowser(LETS_ENCRYPT_TERMS_URL) }
    Button(onClick = onRequest, enabled = agreed && possible) { Text(stringResource(Res.string.acme_get_certificate)) }
}

@Composable
private fun StatusBlock(status: AcmeStatus?, validation: AcmeValidation, host: String, onRequest: () -> Unit) {
    if (status == null) {
        Hint(stringResource(Res.string.acme_status_not_running))
        return
    }
    val step = status.step
    val error = status.error
    if (step != null) {
        Text(stepText(step), modifier = Modifier.padding(top = 8.dp))
    } else if (error != null) {
        Problem(errorText(error))
        if (error == AcmeError.VALIDATION_FAILED) when (validation) {
            AcmeValidation.PORT_443 -> Problem(stringResource(Res.string.acme_validation_failed_port, host))
            AcmeValidation.CNAME -> Problem(stringResource(Res.string.acme_validation_failed_cname))
            AcmeValidation.DNS -> {}
        }
        status.detail?.let { Problem(stringResource(Res.string.acme_error_detail, it)) }
        if (status.nextAttemptAt > 0) {
            Hint(stringResource(Res.string.acme_next_attempt, formatDateTime(status.nextAttemptAt)))
        }
    } else if (status.renewAt > 0) {
        Hint(stringResource(Res.string.acme_status_active, formatDate(status.renewAt)))
    }
    PlainButton(
        stringResource(if (error != null || status.validUntil == 0L) Res.string.acme_try_again else Res.string.acme_renew_now),
        enabled = !status.isBusy, onClick = onRequest
    )
}

/** For the top of the screen: this must not go unnoticed only because the section is folded up. */
@Composable
internal fun UrgentCertificateProblem(status: AcmeStatus) {
    val expired = status.validUntil < System.currentTimeMillis()
    Problem(
        stringResource(
            if (expired) Res.string.acme_urgent_expired else Res.string.acme_urgent_expires,
            formatDate(status.validUntil)
        )
    )
}

private fun formatDate(time: Long): String = DateFormat.getDateInstance().format(Date(time))

private fun formatDateTime(time: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
private fun PlainButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(
        colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
        onClick = onClick,
        enabled = enabled
    ) { Text(text) }
}

@Composable
private fun Hint(text: String) {
    Text(
        text, fontSize = 12.sp, color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        modifier = Modifier.padding(top = 8.dp)
    )
}

@Composable
private fun Problem(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colors.error, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun stepText(step: AcmeStatus.Step): String = stringResource(when (step) {
    AcmeStatus.Step.CONNECTING -> Res.string.acme_step_connecting
    AcmeStatus.Step.WAITING_FOR_DNS -> Res.string.acme_step_waiting_for_dns
    AcmeStatus.Step.VALIDATING -> Res.string.acme_step_validating
    AcmeStatus.Step.ISSUING -> Res.string.acme_step_issuing
})

@Composable
private fun errorText(error: AcmeError): String = stringResource(when (error) {
    AcmeError.NOT_CONFIGURED -> Res.string.acme_needs_domain_name
    AcmeError.DNS_AUTH -> Res.string.acme_error_dns_auth
    AcmeError.DNS_FORBIDDEN -> Res.string.acme_error_dns_forbidden
    AcmeError.DNS_REJECTED -> Res.string.acme_error_dns_rejected
    AcmeError.DNS_FAILURE -> Res.string.acme_error_dns_failure
    AcmeError.VALIDATION_FAILED -> Res.string.acme_error_validation_failed
    AcmeError.PORT_UNSUPPORTED -> Res.string.acme_error_port_unsupported
    AcmeError.REFUSED -> Res.string.acme_error_refused
    AcmeError.RATE_LIMITED -> Res.string.acme_error_rate_limited
    AcmeError.AUTHORITY_FAILURE -> Res.string.acme_error_authority_failure
    AcmeError.NO_CONNECTION -> Res.string.acme_error_no_connection
    AcmeError.INTERNAL -> Res.string.acme_error_internal
})
