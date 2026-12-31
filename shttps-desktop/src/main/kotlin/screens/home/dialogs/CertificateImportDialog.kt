package com.phlox.simpleserver.screens.home.dialogs

import androidx.compose.material.AlertDialog
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.text.font.FontWeight
import com.phlox.simpleserver.shttps_desktop.generated.resources.Res
import com.phlox.simpleserver.shttps_desktop.generated.resources.cancel
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_choose_file
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_needs_certificate
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_needs_certificate_title
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_needs_key
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_needs_key_title
import com.phlox.simpleserver.shttps_desktop.generated.resources.certificate_wrong_key_password
import com.phlox.simpleserver.shttps_desktop.generated.resources.enter_key_password
import com.phlox.simpleserver.shttps_desktop.generated.resources.key_password_for
import org.jetbrains.compose.resources.stringResource

/** What the user is asked for next when a certificate comes in PEM, DER or PKCS#7 files. */
enum class CertificateImportStep { KEY_FILE, CERTIFICATE_FILE, KEY_PASSWORD, KEY_PASSWORD_AGAIN }

@Composable
internal fun CertificateImportDialog(
    step: CertificateImportStep,
    onChooseFile: () -> Unit,
    onPassword: (String) -> Unit,
    onDismiss: () -> Unit
) {
    when (step) {
        CertificateImportStep.KEY_FILE -> OtherFileDialog(
            stringResource(Res.string.certificate_needs_key_title),
            stringResource(Res.string.certificate_needs_key), onChooseFile, onDismiss
        )

        CertificateImportStep.CERTIFICATE_FILE -> OtherFileDialog(
            stringResource(Res.string.certificate_needs_certificate_title),
            stringResource(Res.string.certificate_needs_certificate), onChooseFile, onDismiss
        )

        CertificateImportStep.KEY_PASSWORD, CertificateImportStep.KEY_PASSWORD_AGAIN -> key(step) {
            PasswordDialog(
                title = stringResource(Res.string.key_password_for),
                message = stringResource(
                    if (step == CertificateImportStep.KEY_PASSWORD) Res.string.enter_key_password
                    else Res.string.certificate_wrong_key_password
                ),
                onConfirm = onPassword,
                onDismiss = onDismiss
            )
        }
    }
}

@Composable
private fun OtherFileDialog(title: String, message: String, onChooseFile: () -> Unit, onDismiss: () -> Unit) {
    val colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onChooseFile, colors = colors) {
                Text(stringResource(Res.string.certificate_choose_file))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, colors = colors) { Text(stringResource(Res.string.cancel)) }
        }
    )
}
