package com.phlox.simpleserver.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.AlertDialog
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phlox.simpleserver.ext.ActivationResult
import com.phlox.simpleserver.licensing.EditionLicensing
import com.phlox.simpleserver.shttps_desktop.generated.resources.Res
import com.phlox.simpleserver.shttps_desktop.generated.resources.activate
import com.phlox.simpleserver.shttps_desktop.generated.resources.activate_plus
import com.phlox.simpleserver.shttps_desktop.generated.resources.activate_plus_description
import com.phlox.simpleserver.shttps_desktop.generated.resources.activation_support_hint
import com.phlox.simpleserver.shttps_desktop.generated.resources.cancel
import com.phlox.simpleserver.shttps_desktop.generated.resources.email_key_pair_not_valid
import com.phlox.simpleserver.shttps_desktop.generated.resources.license_activation_error
import com.phlox.simpleserver.shttps_desktop.generated.resources.license_email
import com.phlox.simpleserver.shttps_desktop.generated.resources.license_key
import com.phlox.simpleserver.shttps_desktop.generated.resources.license_key_wrong_length
import com.phlox.simpleserver.shttps_desktop.generated.resources.please_fill_in_all_fields
import com.phlox.simpleserver.utils.openMailTo
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Asks for the e-mail and license key that unlock the edition, the desktop counterpart of the
 * Android app's PlusActivationDialog. What makes a key valid is not known here - the
 * [com.phlox.simpleserver.ext.EditionLicense] answers, and only its verdict is turned into words.
 *
 * Closes itself on success; a license that was accepted but could not be confirmed online yet
 * counts as success, exactly as on Android - it is confirmed on a later start.
 */
@Composable
fun ActivatePlusDialog(
    onDismiss: () -> Unit,
) {
    val license by EditionLicensing.state.collectAsState()
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    //hoisted: the result arrives in a coroutine, where stringResource can not be called
    val incompleteMsg = stringResource(Res.string.please_fill_in_all_fields)
    val wrongLengthMsg = stringResource(Res.string.license_key_wrong_length)
    val invalidPairMsg = stringResource(Res.string.email_key_pair_not_valid)
    val storeErrorMsg = stringResource(Res.string.license_activation_error)

    fun submit() {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            val result = EditionLicensing.activate(email, key)
            busy = false
            when (result) {
                ActivationResult.ACTIVATED, ActivationResult.ACTIVATED_UNVERIFIED -> onDismiss()
                ActivationResult.INCOMPLETE -> error = incompleteMsg
                ActivationResult.WRONG_LENGTH -> error = wrongLengthMsg
                ActivationResult.INVALID_PAIR, ActivationResult.REJECTED -> error = invalidPairMsg
                ActivationResult.ERROR -> error = storeErrorMsg
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        modifier = Modifier.widthIn(min = 420.dp),
        title = {
            Text(
                text = stringResource(Res.string.activate_plus),
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                Text(
                    text = stringResource(Res.string.activate_plus_description),
                    fontSize = 14.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(12.dp))
                TextField(
                    value = email,
                    onValueChange = { email = it; error = null },
                    label = { Text(stringResource(Res.string.license_email)) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        keyboardType = KeyboardType.Email
                    )
                )
                Spacer(modifier = Modifier.height(8.dp))
                TextField(
                    value = key,
                    onValueChange = { key = it; error = null },
                    label = { Text(stringResource(Res.string.license_key)) },
                    enabled = !busy,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None)
                )
                error?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = it, color = MaterialTheme.colors.error, fontSize = 12.sp)
                }
                if (busy) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                license.supportEmail?.let { support ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(Res.string.activation_support_hint),
                        fontSize = 12.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                    )
                    TextButton(
                        onClick = { openMailTo(support) },
                        colors = textButtonColors(contentColor = MaterialTheme.colors.secondaryVariant)
                    ) {
                        Text(support)
                    }
                }
            }
        },
        buttons = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(all = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                    onClick = onDismiss,
                    enabled = !busy
                ) {
                    Text(stringResource(Res.string.cancel))
                }
                TextButton(
                    colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                    onClick = ::submit,
                    enabled = !busy
                ) {
                    Text(stringResource(Res.string.activate))
                }
            }
        }
    )
}
