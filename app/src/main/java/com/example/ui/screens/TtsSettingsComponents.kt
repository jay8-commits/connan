package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AudioMasteringPresets
import com.example.model.PhoneTtsVoiceInfo
import com.example.model.TtsProviderType
import com.example.tts.EdgeTtsConstants
import com.example.tts.PhoneTtsProvider
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextSecondary
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun TtsProviderSelectorCard(
    selectedProvider: TtsProviderType,
    onSelectProvider: (TtsProviderType) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(StudioOutlineSpecular.copy(alpha = 0.65f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(ForgeCoral.copy(alpha = 0.14f))
                        .border(1.dp, ForgeCoral.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = ForgeCoral,
                        modifier = Modifier.size(17.dp)
                    )
                }
                Column {
                    Text(
                        text = "Voice Provider",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "One voice provider is used for the whole video (never mixed)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TtsProviderType.entries.forEach { provider ->
                    val selected = provider == selectedProvider
                    val accent = when (provider) {
                        TtsProviderType.ELEVEN_LABS -> ForgeAmber
                        TtsProviderType.EDGE_VOICE -> ForgeCyan
                        TtsProviderType.PHONE_VOICE -> ForgeMint
                    }
                    Surface(
                        onClick = { onSelectProvider(provider) },
                        color = if (selected) accent.copy(alpha = 0.14f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) accent else StudioOutline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .testTag("tts_provider_option_${provider.storageKey}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                                    )
                                    provider.badge?.let { badgeText ->
                                        Surface(
                                            color = accent.copy(alpha = 0.18f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(0.8.dp, accent.copy(alpha = 0.5f))
                                        ) {
                                            Text(
                                                text = badgeText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = accent,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = provider.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (selected) {
                                Surface(
                                    color = accent,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.Black,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NarrationSpeedSliderBox(
    narrationSpeed: Float,
    subtitle: String,
    onSpeedChange: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioOutline),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val speedLabel = String.format(Locale.US, "%.2fx", narrationSpeed)
            val pacingHint = when {
                narrationSpeed < 0.95f -> "Dramatic Slow"
                narrationSpeed > 1.05f -> "Viral Fast"
                else -> "Natural Balanced"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Narration Speed",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "$pacingHint • $subtitle",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    color = ForgeAmber.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .clickable {
                            onSpeedChange(1.0f)
                            onSpeedCommit(1.0f)
                        }
                        .minimumInteractiveComponentSize()
                        .testTag("narration_speed_reset_badge")
                ) {
                    Text(
                        text = speedLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = ForgeAmber,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Slider(
                value = narrationSpeed,
                onValueChange = { raw ->
                    onSpeedChange(((raw * 100f).roundToInt() / 100f).coerceIn(0.85f, 1.15f))
                },
                onValueChangeFinished = {
                    onSpeedCommit(narrationSpeed)
                },
                valueRange = 0.85f..1.15f,
                colors = SliderDefaults.colors(
                    thumbColor = ForgeAmber,
                    activeTrackColor = ForgeAmber,
                    inactiveTrackColor = StudioOutline
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("narration_speed_slider")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "0.85x Dramatic",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "1.00x Default",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "1.15x Viral",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun TestVoiceButton(
    isTesting: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        border = BorderStroke(1.2.dp, accentColor.copy(alpha = 0.75f)),
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag(testTag)
    ) {
        if (isTesting) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = accentColor
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Stop,
                contentDescription = "Stop voice test",
                tint = accentColor,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text("Stop Voice Test", color = accentColor, fontWeight = FontWeight.Bold)
        } else {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Test voice",
                tint = accentColor,
                modifier = Modifier.size(19.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text("Test Voice (Tagalog Sample)", color = accentColor, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun EdgeVoiceSettingsCard(
    primaryVoice: String,
    secondaryVoice: String,
    narrationSpeed: Float,
    isTesting: Boolean,
    onPrimaryVoiceChange: (String) -> Unit,
    onSecondaryVoiceChange: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    onTestVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeCyan.copy(alpha = 0.55f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeCyan.copy(alpha = 0.14f))
                            .border(1.dp, ForgeCyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = ForgeCyan,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = "Edge Voice Settings",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                Surface(
                    color = ForgeCyan.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "EXPERIMENTAL",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeCyan,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            Text(
                text = "Free Microsoft Edge Read Aloud neural voices — no login and no API key needed. Defaults to Filipino voices (Blessica & Angelo).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                EdgeTtsConstants.PRESET_VOICES.forEach { preset ->
                    val selected = primaryVoice.equals(preset.voiceId, ignoreCase = true)
                    FilterChip(
                        selected = selected,
                        onClick = { onPrimaryVoiceChange(preset.voiceId) },
                        label = {
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ForgeCyan.copy(alpha = 0.18f),
                            selectedLabelColor = ForgeCyan
                        )
                    )
                }
            }

            OutlinedTextField(
                value = primaryVoice,
                onValueChange = { onPrimaryVoiceChange(it.replace("\r", "").replace("\n", "").trim()) },
                label = { Text("Primary Voice (Edge Neural Name)") },
                placeholder = { Text(EdgeTtsConstants.DEFAULT_PRIMARY_VOICE) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edge_primary_voice_input"),
                colors = studioTextFieldColors()
            )

            OutlinedTextField(
                value = secondaryVoice,
                onValueChange = { onSecondaryVoiceChange(it.replace("\r", "").replace("\n", "").trim()) },
                label = { Text("Secondary Voice (Edge Neural Name)") },
                placeholder = { Text(EdgeTtsConstants.DEFAULT_SECONDARY_VOICE) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edge_secondary_voice_input"),
                colors = studioTextFieldColors()
            )

            NarrationSpeedSliderBox(
                narrationSpeed = narrationSpeed,
                subtitle = "Applied via SSML prosody rate",
                onSpeedChange = onSpeedChange,
                onSpeedCommit = onSpeedCommit
            )

            TestVoiceButton(
                isTesting = isTesting,
                accentColor = ForgeCyan,
                onClick = onTestVoice,
                testTag = "test_voice_edge_button"
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneVoiceSettingsCard(
    voices: List<PhoneTtsVoiceInfo>,
    isLoading: Boolean,
    loadError: String?,
    primaryVoice: String,
    secondaryVoice: String,
    narrationSpeed: Float,
    isTesting: Boolean,
    onRefreshVoices: () -> Unit,
    onSelectPrimaryVoice: (String) -> Unit,
    onSelectSecondaryVoice: (String) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSpeedCommit: (Float) -> Unit,
    onTestVoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var primaryDropdownOpen by remember { mutableStateOf(false) }
    var secondaryDropdownOpen by remember { mutableStateOf(false) }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeMint.copy(alpha = 0.55f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeMint.copy(alpha = 0.14f))
                            .border(1.dp, ForgeMint.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneAndroid,
                            contentDescription = null,
                            tint = ForgeMint,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = "Phone Voice (Offline TTS)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(
                    onClick = onRefreshVoices,
                    enabled = !isLoading,
                    modifier = Modifier.testTag("refresh_phone_voices_button")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Scan Phone Voices",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text("Scan", style = MaterialTheme.typography.labelMedium)
                }
            }

            Text(
                text = "Uses built-in Android Text-to-Speech (fil-PH / tl voices). Completely free and works offline.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (isLoading) {
                Row(
                    modifier = Modifier.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ForgeMint)
                    Text(
                        text = "Checking installed Filipino TTS voices...",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            } else if (voices.isEmpty()) {
                Surface(
                    color = ForgeAmber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("phone_no_filipino_voice_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = "No Filipino voice found",
                                tint = ForgeAmber,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Filipino Voice Data Required",
                                style = MaterialTheme.typography.labelLarge,
                                color = ForgeAmber,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = loadError ?: PhoneTtsProvider.NO_FILIPINO_VOICE_MESSAGE,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Button(
                            onClick = {
                                val ttsIntent = Intent("com.android.settings.TTS_SETTINGS")
                                val launched = runCatching { context.startActivity(ttsIntent) }.isSuccess
                                if (!launched) {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ForgeAmber),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_phone_tts_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Open Phone TTS Settings",
                                tint = Color.Black,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Open Phone TTS Settings",
                                color = Color.Black,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else {
                val activePrimary = voices.firstOrNull { it.name.equals(primaryVoice, ignoreCase = true) }
                    ?: voices.first()
                ExposedDropdownMenuBox(
                    expanded = primaryDropdownOpen,
                    onExpandedChange = { primaryDropdownOpen = !primaryDropdownOpen },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = activePrimary.label,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Primary Filipino Voice (${voices.size} available)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = primaryDropdownOpen) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .testTag("phone_primary_voice_dropdown"),
                        colors = studioTextFieldColors()
                    )
                    ExposedDropdownMenu(
                        expanded = primaryDropdownOpen,
                        onDismissRequest = { primaryDropdownOpen = false }
                    ) {
                        voices.forEach { voice ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = voice.label,
                                        fontWeight = if (voice.name == activePrimary.name) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    onSelectPrimaryVoice(voice.name)
                                    primaryDropdownOpen = false
                                }
                            )
                        }
                    }
                }

                val activeSecondary = voices.firstOrNull { it.name.equals(secondaryVoice, ignoreCase = true) }
                ExposedDropdownMenuBox(
                    expanded = secondaryDropdownOpen,
                    onExpandedChange = { secondaryDropdownOpen = !secondaryDropdownOpen },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = activeSecondary?.label ?: "Same as Primary Voice",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Secondary Filipino Voice (Optional)") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = secondaryDropdownOpen) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .testTag("phone_secondary_voice_dropdown"),
                        colors = studioTextFieldColors()
                    )
                    ExposedDropdownMenu(
                        expanded = secondaryDropdownOpen,
                        onDismissRequest = { secondaryDropdownOpen = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Same as Primary Voice") },
                            onClick = {
                                onSelectSecondaryVoice("")
                                secondaryDropdownOpen = false
                            }
                        )
                        voices.forEach { voice ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = voice.label,
                                        fontWeight = if (voice.name == activeSecondary?.name) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    onSelectSecondaryVoice(voice.name)
                                    secondaryDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }

            NarrationSpeedSliderBox(
                narrationSpeed = narrationSpeed,
                subtitle = "Applied via Android setSpeechRate",
                onSpeedChange = onSpeedChange,
                onSpeedCommit = onSpeedCommit
            )

            TestVoiceButton(
                isTesting = isTesting,
                accentColor = ForgeMint,
                onClick = onTestVoice,
                testTag = "test_voice_phone_button"
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecondarySpeakerMapCard(
    speakers: List<String>,
    onAddSpeaker: (String) -> Unit,
    onRemoveSpeaker: (String) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier
) {
    var newSpeaker by remember { mutableStateOf("") }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(StudioOutlineSpecular.copy(alpha = 0.65f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeCoral.copy(alpha = 0.14f))
                            .border(1.dp, ForgeCoral.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.People,
                            contentDescription = null,
                            tint = ForgeCoral,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = "Secondary Voice Speakers",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
                TextButton(
                    onClick = onResetDefaults,
                    modifier = Modifier.testTag("reset_secondary_speakers_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Reset defaults",
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Defaults")
                }
            }

            Text(
                text = "Speakers matching this list (case-insensitive) use the Secondary Voice across all providers. Everyone else (rat, narrator, skeptic, etc.) uses the Primary Voice.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newSpeaker,
                    onValueChange = { newSpeaker = it.replace("\r", "").replace("\n", "") },
                    label = { Text("Add speaker name") },
                    placeholder = { Text("e.g. cat, elder, lola") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("secondary_speaker_input"),
                    colors = studioTextFieldColors()
                )
                Button(
                    onClick = {
                        val clean = newSpeaker.trim()
                        if (clean.isNotEmpty()) {
                            onAddSpeaker(clean)
                            newSpeaker = ""
                        }
                    },
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("add_secondary_speaker_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "Add secondary speaker")
                }
            }

            if (speakers.isEmpty()) {
                Text(
                    text = "No secondary speakers set — all scenes will use the Primary Voice.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    speakers.forEach { spk ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveSpeaker(spk) },
                            label = {
                                Text(
                                    text = spk,
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Remove $spk",
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            colors = InputChipDefaults.inputChipColors(
                                selectedContainerColor = ForgeCoral.copy(alpha = 0.16f),
                                selectedLabelColor = ForgeCoral,
                                selectedTrailingIconColor = ForgeCoral
                            ),
                            modifier = Modifier.testTag("secondary_speaker_chip_$spk")
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AudioMasteringSettingsCard(
    sceneTransitionSwooshEnabled: Boolean,
    darkAmbienceBedEnabled: Boolean,
    voicePitchSemitones: Float,
    onToggleSceneTransitionSwoosh: (Boolean) -> Unit,
    onToggleDarkAmbienceBed: (Boolean) -> Unit,
    onVoicePitchChange: (Float) -> Unit,
    onVoicePitchCommit: (Float) -> Unit,
    onApplyHorrorDocuNoirPreset: () -> Unit,
    onApplyExplainerOtherPreset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isHorrorPreset = abs(voicePitchSemitones - AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES) < 0.02f &&
        sceneTransitionSwooshEnabled == AudioMasteringPresets.HORROR_DOCU_NOIR_SWOOSH_ENABLED &&
        darkAmbienceBedEnabled == AudioMasteringPresets.HORROR_DOCU_NOIR_DARK_AMBIENCE_ENABLED

    val isExplainerPreset = abs(voicePitchSemitones - AudioMasteringPresets.EXPLAINER_OTHER_PITCH_SEMITONES) < 0.02f &&
        sceneTransitionSwooshEnabled == AudioMasteringPresets.EXPLAINER_OTHER_SWOOSH_ENABLED &&
        darkAmbienceBedEnabled == AudioMasteringPresets.EXPLAINER_OTHER_DARK_AMBIENCE_ENABLED

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeCyan.copy(alpha = 0.55f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeCyan.copy(alpha = 0.14f))
                            .border(1.dp, ForgeCyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = ForgeCyan,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "48 kHz Mastering & Niche Presets",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "WSOLA pitch, 80 Hz HPF + 3 kHz EQ, RMS ducking & -1.0 dBFS limiter",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Surface(
                    color = ForgeCyan.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = "48k STEREO",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeCyan,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            // One-tap Niche Preset Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = isHorrorPreset,
                    onClick = onApplyHorrorDocuNoirPreset,
                    label = {
                        Text(
                            text = "Horror / Docu Noir",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isHorrorPreset) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ForgeCoral.copy(alpha = 0.20f),
                        selectedLabelColor = ForgeCoral
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("preset_chip_horror_docu_noir")
                )
                FilterChip(
                    selected = isExplainerPreset,
                    onClick = onApplyExplainerOtherPreset,
                    label = {
                        Text(
                            text = "Explainer / Other Niche",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isExplainerPreset) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ForgeCyan.copy(alpha = 0.20f),
                        selectedLabelColor = ForgeCyan
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("preset_chip_explainer_other")
                )
            }

            // Scene Transition Swoosh toggle switch
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleSceneTransitionSwoosh(!sceneTransitionSwooshEnabled) }
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Scene Transition Swoosh",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Play automatic inter-scene whoosh cuts between scenes",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = sceneTransitionSwooshEnabled,
                        onCheckedChange = onToggleSceneTransitionSwoosh,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = ForgeCyan
                        ),
                        modifier = Modifier.testTag("scene_transition_swoosh_switch")
                    )
                }
            }

            // Dark Ambience Bed toggle switch
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleDarkAmbienceBed(!darkAmbienceBedEnabled) }
                        .minimumInteractiveComponentSize()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Dark Ambience Bed",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Mix -26 dBFS atmospheric horror drone on suspense scenes",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = darkAmbienceBedEnabled,
                        onCheckedChange = onToggleDarkAmbienceBed,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = ForgeCoral
                        ),
                        modifier = Modifier.testTag("dark_ambience_bed_switch")
                    )
                }
            }

            // Voice Pitch (WSOLA) slider (-1.5f .. +1.0f semitones)
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val pitchLabel = String.format(Locale.US, "%+.2f st", voicePitchSemitones)
                    val pitchHint = when {
                        voicePitchSemitones <= -0.50f -> "Deep Noir Narration"
                        voicePitchSemitones >= 0.35f -> "Bright / Upbeat"
                        else -> "Natural / Neutral"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Voice Pitch Shift (WSOLA)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "$pitchHint • Duration-preserving",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Surface(
                            color = ForgeCyan.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .clickable {
                                    onVoicePitchChange(0.0f)
                                    onVoicePitchCommit(0.0f)
                                }
                                .minimumInteractiveComponentSize()
                                .testTag("voice_pitch_reset_badge")
                        ) {
                            Text(
                                text = pitchLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = ForgeCyan,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Slider(
                        value = voicePitchSemitones.coerceIn(
                            AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
                            AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
                        ),
                        onValueChange = { raw ->
                            val snapped = ((raw * 20f).roundToInt() / 20f).coerceIn(
                                AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES,
                                AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES
                            )
                            onVoicePitchChange(snapped)
                        },
                        onValueChangeFinished = {
                            onVoicePitchCommit(voicePitchSemitones)
                        },
                        valueRange = AudioMasteringPresets.MIN_VOICE_PITCH_SEMITONES..AudioMasteringPresets.MAX_VOICE_PITCH_SEMITONES,
                        colors = SliderDefaults.colors(
                            thumbColor = ForgeCyan,
                            activeTrackColor = ForgeCyan,
                            inactiveTrackColor = StudioOutline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("voice_pitch_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "-1.50 st Deeper",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "0.00 st Natural",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "+1.00 st Brighter",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
