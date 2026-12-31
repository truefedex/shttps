package com.phlox.simpleserver.screens.home.dialogs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.Checkbox
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phlox.simpleserver.ServerLimit
import com.phlox.simpleserver.shttps_desktop.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** Edits every [ServerLimit] and the way uploads are written at once, so that saving costs a single restart. */
@Composable
fun ServerLimitsDialog(
    current: Map<ServerLimit, Int>,
    currentAtomicUploads: Boolean,
    onConfirm: (limits: Map<ServerLimit, Int>, atomicUploads: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var texts by remember { mutableStateOf(current.mapValues { it.value.toString() }) }
    var atomicUploads by remember { mutableStateOf(currentAtomicUploads) }
    val valid = texts.all { (limit, text) -> parse(limit, text) != null }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(Res.string.server_limits), fontWeight = FontWeight.Bold)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(Res.string.server_limits_description))
                for ((limit, text) in texts) {
                    val (name, hint) = when (limit) {
                        ServerLimit.MAX_CONNECTIONS ->
                            Res.string.limit_max_connections to Res.string.limit_max_connections_hint
                        ServerLimit.KEEP_ALIVE_SECONDS ->
                            Res.string.limit_keep_alive to Res.string.limit_keep_alive_hint
                        ServerLimit.MEMORY_BODY_MB ->
                            Res.string.limit_memory_body to Res.string.limit_memory_body_hint
                        ServerLimit.TRANSFER_BUFFER_KB ->
                            Res.string.limit_transfer_buffer to Res.string.limit_transfer_buffer_hint
                        ServerLimit.LOG_ENTRIES ->
                            Res.string.limit_log_entries to Res.string.limit_log_entries_hint
                        ServerLimit.LOG_BODY_KB ->
                            Res.string.limit_log_body to Res.string.limit_log_body_hint
                    }
                    val wrong = parse(limit, text) == null
                    Spacer(modifier = Modifier.height(12.dp))
                    TextField(
                        value = text,
                        onValueChange = { typed ->
                            if (typed.length <= 6 && typed.all { it in '0'..'9' }) texts = texts + (limit to typed)
                        },
                        label = { Text(stringResource(name)) },
                        modifier = Modifier.fillMaxWidth(),
                        isError = wrong,
                        singleLine = true
                    )
                    Text(
                        text = stringResource(
                            if (limit.zeroAllowed) Res.string.limit_range_or_zero else Res.string.limit_range,
                            limit.min, limit.max, limit.defaultValue
                        ),
                        fontSize = 12.sp,
                        color = if (wrong) MaterialTheme.colors.error else MaterialTheme.colors.onSurface
                    )
                    Text(
                        text = stringResource(hint),
                        fontSize = 12.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                        .toggleable(atomicUploads, role = Role.Checkbox) { atomicUploads = it },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = atomicUploads, onCheckedChange = null, modifier = Modifier.padding(end = 8.dp))
                    Text(stringResource(Res.string.atomic_uploads))
                }
                Text(
                    text = stringResource(Res.string.atomic_uploads_hint),
                    fontSize = 12.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                )
            }
        },
        buttons = {
            Column(
                modifier = Modifier.fillMaxWidth().padding(all = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                TextButton(
                    colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                    enabled = valid,
                    onClick = {
                        onConfirm(
                            texts.mapValues { (limit, text) -> parse(limit, text) ?: return@TextButton },
                            atomicUploads
                        )
                    }
                ) {
                    Text(stringResource(Res.string.save))
                }
                TextButton(
                    colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                    onClick = {
                        texts = texts.mapValues { it.key.defaultValue.toString() }
                        atomicUploads = false
                    }
                ) {
                    Text(stringResource(Res.string.limits_reset))
                }
                TextButton(
                    colors = textButtonColors(contentColor = MaterialTheme.colors.onSurface),
                    onClick = onDismiss
                ) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    )
}

private fun parse(limit: ServerLimit, text: String): Int? =
    text.toIntOrNull()?.takeIf { limit.clamp(it) == it }
