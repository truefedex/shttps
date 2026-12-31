package com.phlox.simpleserver.screens.home.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.ButtonDefaults.textButtonColors
import androidx.compose.material.Checkbox
import androidx.compose.material.MaterialTheme
import androidx.compose.material.RadioButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.phlox.simpleserver.SHTTPSConfig
import com.phlox.simpleserver.shttps_desktop.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val DEFAULT_MAX_AGE_SECONDS = 3600

private enum class FileCaching { DEFAULT, REVALIDATE, MAX_AGE }

/** Edits [SHTTPSConfig.getFileCacheMaxAgeSeconds] and [SHTTPSConfig.isFileCachePrivate]. */
@Composable
fun FileCachingDialog(
    currentMaxAgeSeconds: Int,
    currentOnlyInBrowser: Boolean,
    onConfirm: (maxAgeSeconds: Int, onlyInBrowser: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var mode by remember {
        mutableStateOf(
            when {
                currentMaxAgeSeconds > 0 -> FileCaching.MAX_AGE
                currentMaxAgeSeconds == SHTTPSConfig.FILE_CACHE_REVALIDATE -> FileCaching.REVALIDATE
                else -> FileCaching.DEFAULT
            }
        )
    }
    var secondsText by remember {
        mutableStateOf((if (currentMaxAgeSeconds > 0) currentMaxAgeSeconds else DEFAULT_MAX_AGE_SECONDS).toString())
    }
    var onlyInBrowser by remember { mutableStateOf(currentOnlyInBrowser) }
    val seconds = secondsText.toIntOrNull()?.takeIf { it > 0 }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(Res.string.file_caching), fontWeight = FontWeight.Bold)
        },
        text = {
            //taller than the smallest window; the buttons stay in view
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = stringResource(Res.string.file_caching_description),
                    fontSize = 14.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(8.dp))
                for ((option, label) in listOf(
                    FileCaching.DEFAULT to Res.string.file_caching_default,
                    FileCaching.REVALIDATE to Res.string.file_caching_revalidate,
                    FileCaching.MAX_AGE to Res.string.file_caching_max_age,
                )) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { mode = option },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == option, onClick = { mode = option })
                        Text(stringResource(label))
                    }
                }
                TextField(
                    value = secondsText,
                    onValueChange = { text ->
                        if (text.length <= 8 && text.all { it in '0'..'9' }) secondsText = text
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = mode == FileCaching.MAX_AGE,
                    isError = mode == FileCaching.MAX_AGE && seconds == null,
                    singleLine = true
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(Res.string.file_caching_max_age_note),
                    fontSize = 12.sp,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onlyInBrowser = !onlyInBrowser },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = onlyInBrowser, onCheckedChange = { onlyInBrowser = it })
                    Text(stringResource(Res.string.file_caching_private))
                }
                Text(
                    text = stringResource(Res.string.file_caching_private_note),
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
                    enabled = mode != FileCaching.MAX_AGE || seconds != null,
                    onClick = {
                        onConfirm(
                            when (mode) {
                                FileCaching.DEFAULT -> SHTTPSConfig.FILE_CACHE_UNSPECIFIED
                                FileCaching.REVALIDATE -> SHTTPSConfig.FILE_CACHE_REVALIDATE
                                FileCaching.MAX_AGE -> seconds ?: return@TextButton
                            },
                            onlyInBrowser
                        )
                    }
                ) {
                    Text(stringResource(Res.string.save))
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
