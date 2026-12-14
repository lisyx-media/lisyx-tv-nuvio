@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.lisyx

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsDetailHeader
import com.nuvio.tv.ui.screens.settings.SettingsGroupCard
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Settings → IPTV, also shown in the TV tab without a server. It lists the servers by name with
 * their subscription end; OK on one opens all its details to change them. "Ajouter un serveur"
 * walks through name, address and MAC (the keyboard's Next goes on to the following field) and
 * then connects. It stays greyed out once a server exists, until several servers are supported.
 */
@Composable
fun IptvSettingsContent(
    viewModel: IptvSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<LisyxPortalField?>(null) }
    /** True while adding a server: each field's keyboard Next opens the following one. */
    var walkthrough by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    /** True while the saved server's details are open. */
    var details by remember { mutableStateOf(false) }
    val notSet = stringResource(R.string.mdblist_not_set)
    val showForm = adding || (details && state.configured)
    val expiryText = when {
        state.expiryLoading -> stringResource(R.string.lisyx_iptv_expiry_loading)
        state.expiry != null -> stringResource(R.string.lisyx_iptv_expires, state.expiry!!)
        else -> stringResource(R.string.lisyx_iptv_expiry_unknown)
    }
    // A new server that connected goes back to the list, where it now appears.
    LaunchedEffect(state.configured) { if (state.configured) adding = false }
    // A removed server leaves nothing to show details of.
    LaunchedEffect(state.configured) { if (!state.configured) details = false }
    BackHandler(enabled = showForm && editing == null) {
        if (adding && !state.configured) viewModel.reset()
        adding = false
        details = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsDetailHeader(
            title = stringResource(R.string.lisyx_iptv_title),
            subtitle = stringResource(R.string.lisyx_iptv_subtitle),
        )
        state.status?.let { status ->
            Text(
                text = stringResource(
                    when (status) {
                        IptvStatus.Connected -> R.string.lisyx_iptv_connected
                        IptvStatus.Unreachable -> R.string.lisyx_iptv_unreachable
                        IptvStatus.Removed -> R.string.lisyx_iptv_removed
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (status == IptvStatus.Unreachable) NuvioTheme.colors.Error else NuvioTheme.colors.TextSecondary,
            )
        }
        state.invalidField?.let { field ->
            Text(
                text = stringResource(
                    when (field) {
                        LisyxPortalField.Name -> R.string.lisyx_iptv_invalid_name
                        LisyxPortalField.Url -> R.string.lisyx_iptv_invalid_url
                        LisyxPortalField.Mac -> R.string.lisyx_iptv_invalid_mac
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.Error,
            )
        }

        SettingsGroupCard(modifier = Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = NuvioTheme.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!showForm) {
                    if (state.configured) {
                        item(key = "iptv_server") {
                            SettingsActionRow(
                                title = state.name.ifBlank { notSet },
                                subtitle = expiryText,
                                leadingIcon = Icons.Default.Dns,
                                onClick = { details = true },
                                modifier = Modifier
                                    .padding(top = NuvioTheme.spacing.xxs)
                                    .then(initialFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
                            )
                        }
                    }
                    item(key = "iptv_add") {
                        SettingsActionRow(
                            title = stringResource(R.string.lisyx_iptv_add),
                            // One server for now: adding a second one comes later.
                            subtitle = stringResource(
                                if (state.configured) R.string.lisyx_iptv_add_soon else R.string.lisyx_iptv_add_hint
                            ),
                            leadingIcon = Icons.Default.Add,
                            enabled = state.loaded && !state.configured,
                            onClick = {
                                adding = true
                                walkthrough = true
                                editing = LisyxPortalField.Name
                            },
                            modifier = if (state.configured) Modifier else Modifier
                                .padding(top = NuvioTheme.spacing.xxs)
                                .then(initialFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
                        )
                    }
                    return@LazyColumn
                }
                item(key = "iptv_name") {
                    SettingsActionRow(
                        title = stringResource(R.string.lisyx_iptv_name),
                        subtitle = stringResource(R.string.lisyx_iptv_name_hint),
                        value = state.name.ifBlank { notSet },
                        leadingIcon = Icons.Default.Dns,
                        onClick = { walkthrough = false; editing = LisyxPortalField.Name },
                        modifier = Modifier
                            .padding(top = NuvioTheme.spacing.xxs)
                            .then(initialFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier),
                    )
                }
                item(key = "iptv_url") {
                    SettingsActionRow(
                        title = stringResource(R.string.lisyx_iptv_url),
                        subtitle = stringResource(R.string.lisyx_iptv_url_hint),
                        value = state.url.ifBlank { notSet },
                        leadingIcon = Icons.Default.Link,
                        onClick = { walkthrough = false; editing = LisyxPortalField.Url },
                    )
                }
                item(key = "iptv_mac") {
                    SettingsActionRow(
                        title = stringResource(R.string.lisyx_iptv_mac),
                        subtitle = stringResource(R.string.lisyx_iptv_mac_hint),
                        value = state.mac.ifBlank { notSet },
                        leadingIcon = Icons.Default.Router,
                        onClick = { walkthrough = false; editing = LisyxPortalField.Mac },
                    )
                }
                if (state.configured) {
                    item(key = "iptv_expiry") {
                        SettingsActionRow(
                            title = stringResource(R.string.lisyx_iptv_expiry),
                            subtitle = null,
                            value = when {
                                state.expiryLoading -> stringResource(R.string.lisyx_iptv_expiry_loading)
                                else -> state.expiry ?: stringResource(R.string.lisyx_iptv_expiry_unknown)
                            },
                            leadingIcon = Icons.Default.Event,
                            onClick = {},
                        )
                    }
                }
                item(key = "iptv_save") {
                    SettingsActionRow(
                        title = stringResource(
                            if (state.saving) R.string.lisyx_iptv_checking else R.string.lisyx_iptv_save
                        ),
                        subtitle = stringResource(R.string.lisyx_iptv_save_hint),
                        leadingIcon = Icons.Default.Save,
                        enabled = state.loaded && !state.saving,
                        onClick = viewModel::save,
                    )
                }
                item(key = "iptv_remove") {
                    SettingsActionRow(
                        title = stringResource(
                            if (state.configured) R.string.lisyx_iptv_remove else R.string.action_cancel
                        ),
                        subtitle = if (state.configured) stringResource(R.string.lisyx_iptv_remove_hint) else null,
                        leadingIcon = Icons.Default.Delete,
                        onClick = {
                            adding = false
                            details = false
                            if (state.configured) viewModel.remove() else viewModel.reset()
                        },
                    )
                }
            }
        }
    }

    editing?.let { field ->
        val (title, value, keyboard) = when (field) {
            LisyxPortalField.Name -> Triple(R.string.lisyx_iptv_name, state.name, KeyboardType.Text)
            LisyxPortalField.Url -> Triple(R.string.lisyx_iptv_url, state.url, KeyboardType.Uri)
            LisyxPortalField.Mac -> Triple(R.string.lisyx_iptv_mac, state.mac, KeyboardType.Ascii)
        }
        val placeholder = when (field) {
            LisyxPortalField.Name -> "Lisyx"
            LisyxPortalField.Url -> "http://serveur.exemple:8080/c/"
            LisyxPortalField.Mac -> "00:1A:79:00:00:00"
        }
        val next = if (walkthrough) {
            when (field) {
                LisyxPortalField.Name -> LisyxPortalField.Url
                LisyxPortalField.Url -> LisyxPortalField.Mac
                LisyxPortalField.Mac -> null
            }
        } else null
        // Lisyx: one dialog per field, or the next field reopens with the text typed in the previous one.
        key(field) { LisyxTextDialog(
            title = stringResource(title),
            initialValue = value,
            placeholder = placeholder,
            keyboardType = keyboard,
            hasNext = next != null,
            onDismiss = { editing = null; walkthrough = false },
            onConfirm = { text ->
                when (field) {
                    LisyxPortalField.Name -> viewModel.setName(text)
                    LisyxPortalField.Url -> viewModel.setUrl(text)
                    LisyxPortalField.Mac -> viewModel.setMac(text)
                }
                editing = next
                // The last field of a new server connects straight away.
                if (walkthrough && next == null) {
                    walkthrough = false
                    viewModel.save()
                }
            },
        ) }
    }
}

/** One-line text entry for the remote: OK opens the system keyboard, Back closes it. */
@Composable
internal fun LisyxTextDialog(
    title: String,
    initialValue: String,
    placeholder: String,
    keyboardType: KeyboardType,
    hasNext: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    var inputFocused by remember { mutableStateOf(false) }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(10.dp)

    LaunchedEffect(Unit) { runCatching { inputFocus.requestFocus() } }

    NuvioDialog(onDismiss = onDismiss, title = title, width = 700.dp) {
        Card(
            onClick = {
                inputFocus.requestFocus()
                keyboard?.show()
            },
            modifier = Modifier.fillMaxWidth().onFocusChanged { inputFocused = it.isFocused || it.hasFocus },
            colors = CardDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundElevated,
                focusedContainerColor = NuvioTheme.colors.BackgroundElevated,
            ),
            border = CardDefaults.border(
                border = Border(BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border), shape = shape),
                focusedBorder = Border(NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape),
            ),
            shape = CardDefaults.shape(shape),
            scale = CardDefaults.scale(focusedScale = 1f),
        ) {
            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = NuvioTheme.spacing.md)) {
                BasicTextField(
                    value = value,
                    onValueChange = { value = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(inputFocus)
                        .onKeyEvent { event ->
                            val center = event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                                event.nativeKeyEvent.keyCode == KeyEvent.KEYCODE_ENTER
                            if (center && event.nativeKeyEvent.action == KeyEvent.ACTION_UP) keyboard?.show()
                            center
                        },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = keyboardType,
                        imeAction = if (hasNext) ImeAction.Next else ImeAction.Done,
                    ),
                    // The Fire TV keyboard may offer Next, Done or Go: each one validates the field.
                    keyboardActions = KeyboardActions(
                        onDone = { keyboard?.hide(); onConfirm(value.trim()) },
                        onNext = { keyboard?.hide(); onConfirm(value.trim()) },
                        onGo = { keyboard?.hide(); onConfirm(value.trim()) },
                        onSend = { keyboard?.hide(); onConfirm(value.trim()) },
                        onSearch = { keyboard?.hide(); onConfirm(value.trim()) },
                    ),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = NuvioTheme.colors.TextPrimary),
                    cursorBrush = SolidColor(if (inputFocused) NuvioTheme.colors.Primary else Color.Transparent),
                    decorationBox = { inner ->
                        if (value.isEmpty()) {
                            Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextTertiary)
                        }
                        inner()
                    },
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundElevated,
                    contentColor = NuvioTheme.colors.TextPrimary,
                ),
            ) { Text(stringResource(R.string.action_cancel)) }
            Spacer(modifier = Modifier.width(NuvioTheme.spacing.sm))
            Button(
                onClick = { onConfirm(value.trim()) },
                colors = ButtonDefaults.colors(
                    containerColor = NuvioTheme.colors.BackgroundCard,
                    contentColor = NuvioTheme.colors.TextPrimary,
                ),
            ) { Text(stringResource(if (hasNext) R.string.lisyx_next else R.string.lisyx_ok)) }
        }
    }
}
