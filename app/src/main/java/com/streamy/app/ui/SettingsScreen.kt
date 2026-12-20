package com.streamy.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamy.app.R
import com.streamy.app.audio.AudioCaptureSource
import com.streamy.app.data.ThemeMode

/*
 * JokoUI daylight about page: slate page, white rounded-xl FieldGroups.
 */

/**
 * App identity, input device, the "keep screen on while live" preference, the LAME LGPL
 * notice (read raw text), and a destructive "clear all profiles" action.
 *
 * Top-level bottom-nav destination: no Back button (the nav bar and system back cover it).
 *
 * Cleartext policy is now split per build type: debug overlay allows it, release is
 * TLS-only for HTTP clients (see network_security_config.xml). This copy documents that.
 */
@Composable
fun SettingsScreen(
    vm: StreamyViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    val inputDevices by vm.inputDevices.collectAsStateWithLifecycle()
    val mic by vm.micSettings.collectAsStateWithLifecycle()
    val selectedDevice = mic.deviceName   // plain val (smart-castable)
    val keepScreenOn by vm.keepScreenOn.collectAsStateWithLifecycle()
    val themeMode by vm.themeMode.collectAsStateWithLifecycle()
    val systemDefault = stringResource(R.string.settings_system_default)
    val selectedDeviceLabel = if (selectedDevice == null) systemDefault
        else inputDevices.firstOrNull { it.name == selectedDevice }?.label ?: selectedDevice
    var deviceExpanded by remember { mutableStateOf(false) }
    var sourceExpanded by remember { mutableStateOf(false) }
    var advancedAudioExpanded by rememberSaveable { mutableStateOf(false) }
    var lameExpanded by rememberSaveable { mutableStateOf(false) }
    var deepFilterExpanded by rememberSaveable { mutableStateOf(false) }
    val routedInput by vm.routedInput.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshInputDevices() }
    var pendingClear by remember { mutableStateOf(false) }

    val version by produceState(initialValue = "—") {
        value = runCatching {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val info = pm.getPackageInfo(context.packageName, 0)
            "${info.versionName} (${if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode})"
        }.getOrDefault("—")
    }

    // Read once; null = unavailable (resolved to a localized line at render time).
    val lameNotice by produceState<String?>(initialValue = "") {
        value = runCatching {
            context.resources.openRawResource(R.raw.lame_notice).bufferedReader().use { it.readText() }
        }.getOrNull()
    }
    val deepFilterNotice by produceState<String?>(initialValue = "") {
        value = runCatching {
            context.resources.openRawResource(R.raw.deepfilternet_notice).bufferedReader().use { it.readText() }
        }.getOrNull()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 24.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        ScreenHeader(
            title = stringResource(R.string.settings_title),
            subtitle = stringResource(R.string.settings_subtitle),
        )

        FieldGroup(stringResource(R.string.settings_group_about)) {
            Text(
                stringResource(R.string.brand_name),
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFamily = StreamyType.Brand,
                    fontWeight = FontWeight.Normal,
                    fontSize = 26.sp,
                    letterSpacing = 0.5.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                stringResource(R.string.settings_about_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.settings_version, version),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        FieldGroup(stringResource(R.string.settings_group_input)) {
            ActiveInputCard(
                routedInput = routedInput?.takeIf { it.isNotBlank() },
                fallbackLabel = selectedDeviceLabel,
            )

            SettingDropdown(
                label = stringResource(R.string.settings_input_label),
                value = selectedDeviceLabel,
                expanded = deviceExpanded,
                onExpandedChange = { deviceExpanded = it },
                onDismiss = { deviceExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text(systemDefault, style = MaterialTheme.typography.bodyMedium) },
                    onClick = { vm.setInputDevice(null); deviceExpanded = false },
                )
                inputDevices.forEach { d ->
                    DropdownMenuItem(
                        text = { Text(d.label, style = MaterialTheme.typography.bodyMedium) },
                        onClick = { vm.setInputDevice(d.name); deviceExpanded = false },
                    )
                }
            }
            Text(
                stringResource(R.string.settings_input_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // Android's AudioSource stays tucked under Advanced so everyday users only see one
            // dropdown (the microphone device). UNPROCESSED stays visible but disabled when the
            // device lacks it, with the reason inline.
            val unprocessedSupported = vm.unprocessedSupported
            val sourceLabel = stringResource(
                when (mic.source) {
                    AudioCaptureSource.VOICE_RECOGNITION -> R.string.settings_source_voice_recognition
                    AudioCaptureSource.MIC -> R.string.settings_source_mic
                    AudioCaptureSource.UNPROCESSED -> R.string.settings_source_unprocessed
                    AudioCaptureSource.VOICE_COMMUNICATION -> R.string.settings_source_voice_communication
                }
            )
            val advancedShape = RoundedCornerShape(8.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(advancedShape)
                    .border(1.dp, MaterialTheme.colorScheme.outline, advancedShape),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = { advancedAudioExpanded = !advancedAudioExpanded })
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.settings_advanced_audio_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = if (advancedAudioExpanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(if (advancedAudioExpanded) R.string.action_collapse else R.string.action_expand),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(visible = advancedAudioExpanded) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    ) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        SettingDropdown(
                            label = stringResource(R.string.settings_source_label),
                            value = sourceLabel,
                            expanded = sourceExpanded,
                            onExpandedChange = { sourceExpanded = it },
                            onDismiss = { sourceExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.settings_source_voice_recognition), style = MaterialTheme.typography.bodyMedium) },
                                onClick = { vm.setCaptureSource(AudioCaptureSource.VOICE_RECOGNITION); sourceExpanded = false },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.settings_source_mic), style = MaterialTheme.typography.bodyMedium) },
                                onClick = { vm.setCaptureSource(AudioCaptureSource.MIC); sourceExpanded = false },
                            )
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(stringResource(R.string.settings_source_unprocessed), style = MaterialTheme.typography.bodyMedium)
                                        if (!unprocessedSupported) {
                                            Text(
                                                stringResource(R.string.settings_source_unprocessed_unsupported),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                },
                                enabled = unprocessedSupported,
                                onClick = { vm.setCaptureSource(AudioCaptureSource.UNPROCESSED); sourceExpanded = false },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.settings_source_voice_communication), style = MaterialTheme.typography.bodyMedium) },
                                onClick = { vm.setCaptureSource(AudioCaptureSource.VOICE_COMMUNICATION); sourceExpanded = false },
                            )
                        }
                        Text(
                            stringResource(R.string.settings_source_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        FieldGroup(stringResource(R.string.settings_group_display)) {
            Text(
                stringResource(R.string.settings_theme),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            // One selectable row per mode (not just the radio dot) so the whole 48dp row is the
            // target and TalkBack reads "<label>, radio button, selected".
            Column(Modifier.selectableGroup()) {
                listOf(
                    ThemeMode.LIGHT to R.string.settings_theme_light,
                    ThemeMode.DARK to R.string.settings_theme_dark,
                    ThemeMode.SYSTEM to R.string.settings_theme_system,
                ).forEach { (mode, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = themeMode == mode,
                                role = Role.RadioButton,
                                onClick = { vm.setThemeMode(mode) },
                            )
                            .padding(vertical = 4.dp),
                    ) {
                        RadioButton(selected = themeMode == mode, onClick = null)
                        Text(
                            stringResource(label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
            // Whole row toggles (Switch has no own click handler) so the 48dp target is the
            // row and TalkBack reads one "switch, on/off" node with its label.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = keepScreenOn,
                        role = Role.Switch,
                        onValueChange = vm::setKeepScreenOn,
                    )
                    .padding(vertical = 4.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.settings_keep_screen_on),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(R.string.settings_keep_screen_on_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                JokoSwitch(checked = keepScreenOn, onCheckedChange = null)
            }
        }

        FieldGroup(stringResource(R.string.settings_group_legal)) {
            LegalNoticeSpoiler(
                title = stringResource(R.string.settings_legal_lame_title),
                subtitle = stringResource(R.string.settings_legal_lame_license),
                body = lameNotice ?: stringResource(R.string.settings_lame_unavailable),
                expanded = lameExpanded,
                onToggle = { lameExpanded = !lameExpanded },
            )
            LegalNoticeSpoiler(
                title = stringResource(R.string.settings_legal_deepfilternet_title),
                subtitle = stringResource(R.string.settings_legal_deepfilternet_license),
                body = deepFilterNotice ?: stringResource(R.string.settings_deepfilternet_unavailable),
                expanded = deepFilterExpanded,
                onToggle = { deepFilterExpanded = !deepFilterExpanded },
            )
            Text(
                stringResource(R.string.settings_cleartext_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }

        FieldGroup(stringResource(R.string.settings_group_data)) {
            Text(
                pluralStringResource(R.plurals.settings_profiles_stored, profiles.size, profiles.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            JokoOutlineButton(
                text = stringResource(R.string.settings_clear_all),
                onClick = { pendingClear = true },
                enabled = profiles.isNotEmpty(),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (pendingClear) {
        AlertDialog(
            onDismissRequest = { pendingClear = false },
            title = { Text(stringResource(R.string.settings_clear_title)) },
            text = {
                Text(
                    stringResource(R.string.settings_clear_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearAllProfiles()
                    pendingClear = false
                }) {
                    Text(
                        stringResource(R.string.action_clear),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = false }) {
                    Text(stringResource(R.string.action_cancel), style = MaterialTheme.typography.labelLarge)
                }
            },
        )
    }
}

/** Prominent readout for the live routed microphone (or the selected standby mic). */
@Composable
private fun ActiveInputCard(
    routedInput: String?,
    fallbackLabel: String,
) {
    val isLive = routedInput != null
    val shape = RoundedCornerShape(8.dp)
    val bg = if (isLive) MaterialTheme.colorScheme.secondary.copy(alpha = 0.12f)
    else MaterialTheme.colorScheme.surfaceVariant
    val border = if (isLive) MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
    else MaterialTheme.colorScheme.outline
    val dot = if (isLive) MaterialTheme.colorScheme.secondary
    else MaterialTheme.colorScheme.outlineVariant

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Box(
            Modifier
                .size(10.dp)
                .background(dot, CircleShape),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = stringResource(
                    if (isLive) R.string.settings_active_input_label
                    else R.string.settings_active_input_standby_label,
                ),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isLive) MaterialTheme.colorScheme.onSecondaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = routedInput ?: fallbackLabel,
                style = if (isLive) MaterialTheme.typography.titleMedium
                else MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Collapsible license notice box (one per bundled third-party module). */
@Composable
private fun LegalNoticeSpoiler(
    title: String,
    subtitle: String,
    body: String,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(if (expanded) R.string.action_collapse else R.string.action_expand),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Text(
                    body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}
