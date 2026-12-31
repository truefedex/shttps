package com.phlox.simpleserver.screens.home.dialogs

import androidx.compose.material.AlertDialog
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import com.phlox.simpleserver.shttps_desktop.generated.resources.Res
import com.phlox.simpleserver.shttps_desktop.generated.resources.cancel
import com.phlox.simpleserver.shttps_desktop.generated.resources.generate_new_certificate
import com.phlox.simpleserver.shttps_desktop.generated.resources.generate_new_certificate_message
import com.phlox.simpleserver.shttps_desktop.generated.resources.ok
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun GenerateCertificateDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.generate_new_certificate), fontWeight = FontWeight.Bold) },
        text = { Text(stringResource(Res.string.generate_new_certificate_message)) },
        confirmButton = {
            TextButton(
                colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                onClick = onConfirm,
            ) { Text(stringResource(Res.string.ok)) }
        },
        dismissButton = {
            TextButton(
                colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                onClick = onDismiss,
            ) { Text(stringResource(Res.string.cancel)) }
        },
    )
}
