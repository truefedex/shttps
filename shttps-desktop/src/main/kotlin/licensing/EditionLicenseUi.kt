package com.phlox.simpleserver.licensing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.phlox.simpleserver.shttps_desktop.generated.resources.Res
import com.phlox.simpleserver.shttps_desktop.generated.resources.activate_plus
import com.phlox.simpleserver.shttps_desktop.generated.resources.buy_plus
import com.phlox.simpleserver.shttps_desktop.generated.resources.plus_locked_screen_share
import com.phlox.simpleserver.utils.openUrlInBrowser
import org.jetbrains.compose.resources.stringResource

/** "Activate PLUS", and "Buy PLUS" when the license says where to buy one. */
@Composable
fun EditionLicenseButtons(onActivate: () -> Unit, modifier: Modifier = Modifier) {
    val license by EditionLicensing.state.collectAsState()
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(onClick = onActivate) {
            Text(stringResource(Res.string.activate_plus))
        }
        license.purchaseUrl?.let { url ->
            TextButton(
                onClick = { openUrlInBrowser(url) },
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colors.secondaryVariant
                )
            ) {
                Text(stringResource(Res.string.buy_plus))
            }
        }
    }
}

/**
 * Stands in for the remote screen settings while the edition is locked: says what the section
 * would offer and how to get it, rather than hiding it the way a build without capture does.
 */
@Composable
fun ScreenShareLockedNotice(onActivate: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            text = stringResource(Res.string.plus_locked_screen_share),
            style = MaterialTheme.typography.body2,
        )
        EditionLicenseButtons(onActivate = onActivate, modifier = Modifier.padding(top = 8.dp))
    }
}
