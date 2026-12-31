package com.phlox.simpleserver.screens.home.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.AlertDialog
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phlox.simpleserver.ddns.HostVerification
import com.phlox.simpleserver.shttps_desktop.generated.resources.Res
import com.phlox.simpleserver.shttps_desktop.generated.resources.cancel
import com.phlox.simpleserver.shttps_desktop.generated.resources.host_verification_allowed
import com.phlox.simpleserver.shttps_desktop.generated.resources.host_verification_allowed_domain
import com.phlox.simpleserver.shttps_desktop.generated.resources.host_verification_description
import com.phlox.simpleserver.shttps_desktop.generated.resources.host_verification_invalid
import com.phlox.simpleserver.shttps_desktop.generated.resources.host_verification_names
import com.phlox.simpleserver.shttps_desktop.generated.resources.host_verification_names_hint
import com.phlox.simpleserver.shttps_desktop.generated.resources.save
import com.phlox.simpleserver.shttps_desktop.generated.resources.verify_host_http_header
import org.jetbrains.compose.resources.stringResource

@Composable
fun HostnameDialog(
    names: String,
    ownNames: List<String>,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember { mutableStateOf(names) }
    val invalid = HostVerification.findInvalid(text)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(Res.string.verify_host_http_header),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.host_verification_description))
                Text(
                    if (ownNames.isEmpty()) stringResource(Res.string.host_verification_allowed)
                    else stringResource(Res.string.host_verification_allowed_domain, ownNames.joinToString())
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(Res.string.host_verification_names)) },
                    isError = invalid != null,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Text(
                    text = if (invalid == null) stringResource(Res.string.host_verification_names_hint)
                    else stringResource(Res.string.host_verification_invalid, invalid),
                    fontSize = 12.sp,
                    color = if (invalid == null) MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                    else MaterialTheme.colors.error
                )
            }
        },
        buttons = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(all = 8.dp),
                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
            ) {
                TextButton(
                    colors = textButtonColors(
                        contentColor = MaterialTheme.colors.onSurface
                    ),
                    onClick = { onConfirm(text) },
                    enabled = invalid == null
                ) {
                    Text(stringResource(Res.string.save))
                }
                TextButton(
                    colors = textButtonColors(
                        contentColor = MaterialTheme.colors.onSurface
                    ),
                    onClick = onDismiss
                ) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    )
}
