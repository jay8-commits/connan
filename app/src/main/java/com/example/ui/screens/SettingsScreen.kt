package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BuiltInPrompts
import com.example.model.AudioMasteringPresets
import com.example.model.TtsProviderType
import com.example.tts.DetectedVoice
import com.example.tts.ElevenLabsClient
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCrimson
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.viewmodel.DetectionBannerState
import com.example.ui.viewmodel.MainViewModel

private val EmeraldSuccess = Color(0xFF10B981)

@Composable
fun ApiSettingsScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    SettingsScreen(viewModel = viewModel, modifier = modifier)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val previewCustomSprites by viewModel.previewCustomSprites.collectAsStateWithLifecycle()
    val isCheckingCredits by viewModel.isCheckingCredits.collectAsStateWithLifecycle()

    val detectedVoices by viewModel.detectedVoices.collectAsStateWithLifecycle()
    val isDetectingVoices by viewModel.isDetectingVoices.collectAsStateWithLifecycle()
    val voiceDetectionBanner by viewModel.voiceDetectionBanner.collectAsStateWithLifecycle()

    val phoneVoices by viewModel.phoneVoices.collectAsStateWithLifecycle()
    val isLoadingPhoneVoices by viewModel.isLoadingPhoneVoices.collectAsStateWithLifecycle()
    val phoneVoiceLoadError by viewModel.phoneVoiceLoadError.collectAsStateWithLifecycle()
    val testingVoiceProvider by viewModel.testingVoiceProvider.collectAsStateWithLifecycle()
    val testingVoiceSlotId by viewModel.testingVoiceSlotId.collectAsStateWithLifecycle()
    val isRunning3dDoctor by viewModel.isRunning3dDoctor.collectAsStateWithLifecycle()
    val doctor3dLiveStatus by viewModel.doctor3dLiveStatus.collectAsStateWithLifecycle()
    val sfxCacheStats by viewModel.sfxCacheStats.collectAsStateWithLifecycle()
    val imageCacheStats by viewModel.imageCacheStats.collectAsStateWithLifecycle()
    val videoCacheStats by viewModel.videoCacheStats.collectAsStateWithLifecycle()
    var show3dDoctorDialog by remember { mutableStateOf(false) }

    fun cleanInput(raw: String): String =
        raw.replace("\r", "").replace("\n", "").trim()

    var newElevenKey by remember { mutableStateOf("") }
    var showNewElevenKey by remember { mutableStateOf(false) }
    var freesoundApiKeyInput by remember { mutableStateOf(settings.effectiveFreesoundApiKey) }
    var showFreesoundKey by remember { mutableStateOf(false) }
    var pexelsApiKeyInput by remember { mutableStateOf(settings.effectivePexelsApiKey) }
    var showPexelsKey by remember { mutableStateOf(false) }
    var ttsBaseUrl by remember { mutableStateOf(settings.effectiveTtsBaseUrl) }
    var ttsModelId by remember { mutableStateOf(settings.effectiveTtsModelId) }
    var ttsModelDropdownExpanded by remember { mutableStateOf(false) }
    var voiceIdInput by remember { mutableStateOf(settings.effectiveVoiceId) }
    var secondaryVoiceIdInput by remember { mutableStateOf(settings.effectiveSecondaryVoiceId) }
    var voiceDropdownExpanded by remember { mutableStateOf(false) }
    var edgePrimaryVoiceInput by remember { mutableStateOf(settings.effectiveEdgePrimaryVoice) }
    var edgeSecondaryVoiceInput by remember { mutableStateOf(settings.effectiveEdgeSecondaryVoice) }
    var narrationSpeed by remember { mutableFloatStateOf(settings.narrationSpeed) }
    var voicePitchSemitones by remember { mutableFloatStateOf(settings.effectiveVoicePitchSemitones) }

    LaunchedEffect(Unit) {
        viewModel.refreshSfxCacheStats()
        viewModel.refreshImageCacheStats()
        viewModel.refreshVideoCacheStats()
    }

    LaunchedEffect(settings) {
        freesoundApiKeyInput = settings.effectiveFreesoundApiKey
        pexelsApiKeyInput = settings.effectivePexelsApiKey
        ttsBaseUrl = settings.effectiveTtsBaseUrl
        ttsModelId = settings.effectiveTtsModelId
        voiceIdInput = settings.effectiveVoiceId
        secondaryVoiceIdInput = settings.effectiveSecondaryVoiceId
        edgePrimaryVoiceInput = settings.effectiveEdgePrimaryVoice
        edgeSecondaryVoiceInput = settings.effectiveEdgeSecondaryVoice
        narrationSpeed = settings.narrationSpeed
        voicePitchSemitones = settings.effectiveVoicePitchSemitones
    }

    LaunchedEffect(settings.ttsProvider) {
        if (settings.ttsProvider == TtsProviderType.PHONE_VOICE && phoneVoices.isEmpty()) {
            viewModel.refreshPhoneVoices()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "TWIS",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = ForgeAmber,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "• API & Studio Settings",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "Voice provider, dual-speaker routing, custom sprites, BGM, and pronunciation rules",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // 1. TTS PROVIDER SWITCH (ElevenLabs / Edge Voice / Phone Voice)
            TtsProviderSelectorCard(
                selectedProvider = settings.ttsProvider,
                onSelectProvider = { viewModel.setTtsProvider(it) }
            )

            // 2. ACTIVE PROVIDER SETTINGS ONLY (Plus ElevenLabs quota ONLY when ElevenLabs selected)
            when (settings.ttsProvider) {
                TtsProviderType.ELEVEN_LABS -> {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudioSurface),
                        border = BorderStroke(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                colors = listOf(StudioOutlineSpecular, StudioOutline)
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
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(ForgeAmber.copy(alpha = 0.14f))
                                            .border(1.dp, ForgeAmber.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Key,
                                            contentDescription = null,
                                            tint = ForgeAmber,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                    Text(
                                        text = "ElevenLabs / Proxy",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = { viewModel.checkAllElevenLabsCredits(ttsBaseUrl) },
                                    enabled = !isCheckingCredits,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("check_credits_button")
                                ) {
                                    if (isCheckingCredits) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.Refresh,
                                            contentDescription = "Check Credits",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        text = "Check Credits",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            Text(
                                text = "Supports official ElevenLabs keys and third-party proxy endpoints with automatic voice listing & word-level timing.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            OutlinedTextField(
                                value = ttsBaseUrl,
                                onValueChange = { raw ->
                                    val clean = cleanInput(raw)
                                    ttsBaseUrl = clean
                                    viewModel.setTtsBaseUrl(clean)
                                },
                                label = { Text("TTS Base URL") },
                                placeholder = { Text("https://api.elevenlabs.io") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("tts_base_url_input"),
                                colors = studioTextFieldColors()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = newElevenKey,
                                    onValueChange = { newElevenKey = cleanInput(it) },
                                    label = { Text("Add ElevenLabs xi-api-key") },
                                    singleLine = true,
                                    visualTransformation = if (showNewElevenKey) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(
                                            onClick = { showNewElevenKey = !showNewElevenKey },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (showNewElevenKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = if (showNewElevenKey) "Hide TTS key" else "Show TTS key"
                                            )
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("elevenlabs_key_input"),
                                    colors = studioTextFieldColors()
                                )
                                Button(
                                    onClick = {
                                        viewModel.addElevenLabsKey(newElevenKey, ttsBaseUrl)
                                        newElevenKey = ""
                                    },
                                    modifier = Modifier
                                        .height(52.dp)
                                        .testTag("add_elevenlabs_key_button")
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Add key")
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.detectVoicesAndCredits(
                                            ttsBaseUrl = ttsBaseUrl,
                                            draftApiKey = newElevenKey
                                        )
                                    },
                                    enabled = !isDetectingVoices,
                                    border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.7f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("detect_voices_button")
                                ) {
                                    if (isDetectingVoices) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = ForgeAmber
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text("Detecting Voices & Credits...", color = ForgeAmber, fontWeight = FontWeight.Bold)
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.GraphicEq,
                                            contentDescription = "Detect Voices & Credits",
                                            tint = ForgeAmber,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text("Detect Voices & Credits", color = ForgeAmber, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }

                            voiceDetectionBanner?.let { banner ->
                                DetectionStatusBanner(
                                    state = banner,
                                    modifier = Modifier.testTag("voice_detection_banner")
                                )
                            }

                            val voiceOptions: List<DetectedVoice> = remember(detectedVoices) {
                                if (detectedVoices.isNotEmpty()) {
                                    detectedVoices
                                } else {
                                    BuiltInPrompts.VOICE_PRESETS.map {
                                        DetectedVoice(voiceId = it.id, name = it.name, category = it.tag)
                                    }
                                }
                            }
                            val activeVoiceDisplay = remember(settings.selectedVoiceId, voiceOptions) {
                                val match = voiceOptions.firstOrNull { it.voiceId == settings.selectedVoiceId }
                                if (match != null) {
                                    "${match.name} (${match.category}) • ${match.voiceId}"
                                } else {
                                    settings.selectedVoiceId
                                }
                            }

                            ExposedDropdownMenuBox(
                                expanded = voiceDropdownExpanded,
                                onExpandedChange = { voiceDropdownExpanded = !voiceDropdownExpanded },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = activeVoiceDisplay,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = {
                                        Text(
                                            if (detectedVoices.isNotEmpty()) {
                                                "Voice Picker (${detectedVoices.size} detected)"
                                            } else {
                                                "Voice Picker (Built-in presets — tap Detect Voices)"
                                            }
                                        )
                                    },
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = voiceDropdownExpanded)
                                    },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                        .testTag("voice_picker_dropdown"),
                                    colors = studioTextFieldColors()
                                )
                                ExposedDropdownMenu(
                                    expanded = voiceDropdownExpanded,
                                    onDismissRequest = { voiceDropdownExpanded = false }
                                ) {
                                    voiceOptions.forEach { voice ->
                                        val isSelected = voice.voiceId == settings.selectedVoiceId
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        Text(
                                                            text = voice.name,
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                            color = if (isSelected) ForgeAmber else MaterialTheme.colorScheme.onSurface
                                                        )
                                                        Surface(
                                                            color = ForgeAmber.copy(alpha = 0.14f),
                                                            shape = RoundedCornerShape(6.dp)
                                                        ) {
                                                            Text(
                                                                text = voice.category,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = ForgeAmber,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = voice.voiceId,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            },
                                            onClick = {
                                                voiceIdInput = voice.voiceId
                                                viewModel.selectVoiceId(voice.voiceId)
                                                voiceDropdownExpanded = false
                                            }
                                        )
                                    }
                                }
                            }

                            val activeModelPreset = remember(ttsModelId) {
                                ElevenLabsClient.SUPPORTED_TTS_MODEL_PRESETS.firstOrNull {
                                    it.id.equals(ttsModelId.trim(), ignoreCase = true)
                                }
                            }
                            ExposedDropdownMenuBox(
                                expanded = ttsModelDropdownExpanded,
                                onExpandedChange = { ttsModelDropdownExpanded = !ttsModelDropdownExpanded },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedTextField(
                                    value = activeModelPreset?.let { "${it.id} (${it.subtitle})" } ?: ttsModelId,
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("ElevenLabs Voice Model") },
                                    trailingIcon = {
                                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = ttsModelDropdownExpanded)
                                    },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                        .testTag("tts_model_picker_dropdown"),
                                    colors = studioTextFieldColors()
                                )
                                ExposedDropdownMenu(
                                    expanded = ttsModelDropdownExpanded,
                                    onDismissRequest = { ttsModelDropdownExpanded = false }
                                ) {
                                    ElevenLabsClient.SUPPORTED_TTS_MODEL_PRESETS.forEach { preset ->
                                        val isSelected = ttsModelId.equals(preset.id, ignoreCase = true)
                                        DropdownMenuItem(
                                            text = {
                                                Column {
                                                    Text(
                                                        text = preset.title,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                        color = if (isSelected) ForgeAmber else MaterialTheme.colorScheme.onSurface
                                                    )
                                                    Text(
                                                        text = preset.subtitle,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            },
                                            onClick = {
                                                ttsModelId = preset.id
                                                viewModel.setTtsModelId(preset.id)
                                                ttsModelDropdownExpanded = false
                                            },
                                            modifier = Modifier.testTag("tts_model_option_${preset.id}")
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ElevenLabsClient.SUPPORTED_TTS_MODEL_PRESETS.forEach { preset ->
                                    val isSelected = ttsModelId.equals(preset.id, ignoreCase = true)
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            ttsModelId = preset.id
                                            viewModel.setTtsModelId(preset.id)
                                        },
                                        label = {
                                            Text(
                                                text = when (preset.id) {
                                                    ElevenLabsClient.DEFAULT_TTS_MODEL_ID -> "eleven_v4 (Default)"
                                                    ElevenLabsClient.TURBO_V4_TTS_MODEL_ID -> "eleven_v4_turbo"
                                                    else -> "eleven_multilingual_v2"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ForgeAmber.copy(alpha = 0.20f),
                                            selectedLabelColor = ForgeAmber
                                        ),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("tts_model_chip_${preset.id}")
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = voiceIdInput,
                                    onValueChange = { raw ->
                                        val clean = cleanInput(raw)
                                        voiceIdInput = clean
                                        viewModel.selectVoiceId(clean)
                                    },
                                    label = { Text("Primary Voice ID (Narrator)") },
                                    placeholder = { Text("N2IVS1w4EtoT3dr4eOWO") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_voice_id_input"),
                                    colors = studioTextFieldColors()
                                )
                                OutlinedTextField(
                                    value = ttsModelId,
                                    onValueChange = { raw ->
                                        val clean = cleanInput(raw)
                                        ttsModelId = clean
                                        viewModel.setTtsModelId(clean)
                                    },
                                    label = { Text("TTS Model ID") },
                                    placeholder = { Text("eleven_v4") },
                                    singleLine = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("tts_model_id_input"),
                                    colors = studioTextFieldColors()
                                )
                            }

                            OutlinedTextField(
                                value = secondaryVoiceIdInput,
                                onValueChange = { raw ->
                                    val clean = cleanInput(raw)
                                    secondaryVoiceIdInput = clean
                                    viewModel.setSecondaryVoiceId(clean)
                                },
                                label = { Text("Secondary Voice ID (Character 2 — Optional)") },
                                placeholder = {
                                    Text("Used for: ${settings.secondarySpeakerNames.joinToString(", ").ifBlank { "cat" }}")
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_secondary_voice_id_input"),
                                colors = studioTextFieldColors()
                            )

                            // ElevenLabs Credits / Quota Cards (ONLY shown when ElevenLabs is selected)
                            if (settings.elevenLabsKeys.isEmpty()) {
                                Surface(
                                    color = StudioSurfaceElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("elevenlabs_credits_empty_card")
                                ) {
                                    Text(
                                        text = "No ElevenLabs keys added yet. Add a key above for voice synthesis with word-level alignment.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            } else {
                                settings.elevenLabsKeys.forEach { entry ->
                                    Surface(
                                        color = StudioSurfaceElevated,
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, StudioOutline),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = entry.maskedKey,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                val statusText = when {
                                                    entry.lastError != null -> "Status: ${entry.lastError}"
                                                    entry.remainingChars != null ->
                                                        "${entry.remainingChars} / ${entry.limitChars ?: "?"} chars left (${entry.tier ?: "free"})"
                                                    else -> "Tap Check Credits to verify quota"
                                                }
                                                Text(
                                                    text = statusText,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (entry.lastError != null) {
                                                        MaterialTheme.colorScheme.error
                                                    } else {
                                                        ForgeMint
                                                    }
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.removeElevenLabsKey(entry.key) },
                                                modifier = Modifier.size(48.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Delete,
                                                    contentDescription = "Remove Key",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            NarrationSpeedSliderBox(
                                narrationSpeed = narrationSpeed,
                                subtitle = "Passed to ElevenLabs voice_settings",
                                onSpeedChange = { narrationSpeed = it },
                                onSpeedCommit = { viewModel.setNarrationSpeed(it) }
                            )

                            TestVoiceButton(
                                isTesting = testingVoiceProvider == TtsProviderType.ELEVEN_LABS && testingVoiceSlotId == null,
                                accentColor = ForgeAmber,
                                onClick = {
                                    viewModel.testVoice(
                                        providerOverride = TtsProviderType.ELEVEN_LABS,
                                        voiceOverride = voiceIdInput,
                                        speedOverride = narrationSpeed
                                    )
                                },
                                testTag = "test_voice_elevenlabs_button"
                            )

                            Button(
                                onClick = {
                                    viewModel.saveTtsSettings(
                                        ttsBaseUrl = ttsBaseUrl,
                                        ttsModelId = ttsModelId,
                                        selectedVoiceId = voiceIdInput,
                                        secondaryVoiceId = secondaryVoiceIdInput,
                                        narrationSpeed = narrationSpeed
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("save_settings_button"),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ForgeCoral,
                                    contentColor = Color(0xFF07080B)
                                )
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = "Save Audio Settings")
                                Spacer(Modifier.width(8.dp))
                                Text("Save Audio & Voice Settings", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }

                TtsProviderType.EDGE_VOICE -> {
                    EdgeVoiceSettingsCard(
                        primaryVoice = edgePrimaryVoiceInput,
                        secondaryVoice = edgeSecondaryVoiceInput,
                        narrationSpeed = narrationSpeed,
                        isTesting = testingVoiceProvider == TtsProviderType.EDGE_VOICE && testingVoiceSlotId == null,
                        onPrimaryVoiceChange = { v ->
                            edgePrimaryVoiceInput = v
                            viewModel.setEdgePrimaryVoice(v)
                        },
                        onSecondaryVoiceChange = { v ->
                            edgeSecondaryVoiceInput = v
                            viewModel.setEdgeSecondaryVoice(v)
                        },
                        onSpeedChange = { narrationSpeed = it },
                        onSpeedCommit = { viewModel.setNarrationSpeed(it) },
                        onTestVoice = {
                            viewModel.testVoice(
                                providerOverride = TtsProviderType.EDGE_VOICE,
                                voiceOverride = edgePrimaryVoiceInput,
                                speedOverride = narrationSpeed
                            )
                        }
                    )
                }

                TtsProviderType.PHONE_VOICE -> {
                    PhoneVoiceSettingsCard(
                        voices = phoneVoices,
                        isLoading = isLoadingPhoneVoices,
                        loadError = phoneVoiceLoadError,
                        primaryVoice = settings.effectivePhonePrimaryVoice,
                        secondaryVoice = settings.effectivePhoneSecondaryVoice,
                        narrationSpeed = narrationSpeed,
                        isTesting = testingVoiceProvider == TtsProviderType.PHONE_VOICE && testingVoiceSlotId == null,
                        onRefreshVoices = { viewModel.refreshPhoneVoices() },
                        onSelectPrimaryVoice = { viewModel.setPhonePrimaryVoice(it) },
                        onSelectSecondaryVoice = { viewModel.setPhoneSecondaryVoice(it) },
                        onSpeedChange = { narrationSpeed = it },
                        onSpeedCommit = { viewModel.setNarrationSpeed(it) },
                        onTestVoice = {
                            viewModel.testVoice(
                                providerOverride = TtsProviderType.PHONE_VOICE,
                                voiceOverride = settings.effectivePhonePrimaryVoice,
                                speedOverride = narrationSpeed
                            )
                        }
                    )
                }
            }

            // 2B. EXTRA CHARACTER VOICES (Unlimited / Quick +3)
            ExtraCharacterVoicesCard(
                slots = settings.extraVoiceSlots,
                activeProvider = settings.ttsProvider,
                detectedElevenVoices = detectedVoices,
                phoneVoices = phoneVoices,
                testingSlotId = testingVoiceSlotId,
                onAddOneSlot = { viewModel.addExtraVoiceSlots(1) },
                onAddThreeSlots = { viewModel.addExtraVoiceSlots(3) },
                onUpdateLabel = { slotId, label -> viewModel.updateExtraVoiceSlotLabel(slotId, label) },
                onUpdateVoice = { slotId, provider, voice ->
                    viewModel.updateExtraVoiceSlotVoice(slotId, provider, voice)
                },
                onAddSpeakers = { slotId, raw -> viewModel.addExtraVoiceSlotSpeakers(slotId, raw) },
                onRemoveSpeaker = { slotId, spk -> viewModel.removeExtraVoiceSlotSpeaker(slotId, spk) },
                onRemoveSlot = { slotId -> viewModel.removeExtraVoiceSlot(slotId) },
                onTestSlotVoice = { slotId, voice ->
                    viewModel.testVoice(
                        providerOverride = settings.ttsProvider,
                        voiceOverride = voice,
                        speedOverride = narrationSpeed,
                        slotKeyOverride = slotId
                    )
                }
            )

            // 3. VIDEO QUALITY & CAPTION STYLE PRESETS
            VideoQualityAndCaptionSettingsCard(
                selectedQuality = settings.videoQuality,
                selectedCaptionStyle = settings.captionStyle,
                burnCaptionsEnabled = settings.burnCaptionsEnabled,
                exportSrtEnabled = settings.exportSrtFileEnabled,
                onSelectQuality = { viewModel.setVideoQuality(it) },
                onSelectCaptionStyle = { viewModel.setCaptionStyle(it) },
                onToggleBurnCaptions = { viewModel.setBurnCaptionsEnabled(it) },
                onToggleExportSrt = { viewModel.setExportSrtFileEnabled(it) }
            )

            // 3B. SAFE 3D MODE & 3D DOCTOR
            Safe3dSettingsCard(
                selectedMode = settings.safe3dMode,
                doctorReport = settings.doctor3dReport,
                rememberedTier = settings.rememberedDevice3dTier,
                isRunningDoctor = isRunning3dDoctor,
                liveDoctorStatus = doctor3dLiveStatus,
                onSelectMode = { viewModel.setSafe3dMode(it) },
                onRunDoctor = { viewModel.run3dDoctor() },
                onOpenDoctorDialog = { show3dDoctorDialog = true }
            )

            // 4. EDITABLE SECONDARY SPEAKER MAP (Applies to every provider)
            SecondarySpeakerMapCard(
                speakers = settings.secondarySpeakerNames,
                onAddSpeaker = { viewModel.addSecondarySpeaker(it) },
                onRemoveSpeaker = { viewModel.removeSecondarySpeaker(it) },
                onResetDefaults = { viewModel.resetSecondarySpeakers() }
            )

            // 4. CUSTOM PNG CHARACTER SPRITE MANAGER
            CharacterSpriteManagerCard(
                customSpritePaths = settings.customSpritePaths,
                previewSprites = previewCustomSprites,
                stickerOutlineEnabled = settings.spriteStickerOutline,
                onImportSprite = { role, uri -> viewModel.importCharacterSprite(role, uri) },
                onRemoveSprite = { role -> viewModel.removeCharacterSprite(role) },
                onToggleStickerOutline = { viewModel.setSpriteStickerOutline(it) }
            )

            // 4B. 48 kHz AUDIO MASTERING & NICHE PRESETS
            AudioMasteringSettingsCard(
                sceneTransitionSwooshEnabled = settings.sceneTransitionSwooshEnabled,
                bgmSourceMode = settings.bgmSourceMode,
                voicePitchSemitones = voicePitchSemitones,
                onToggleSceneTransitionSwoosh = { viewModel.setSceneTransitionSwooshEnabled(it) },
                onVoicePitchChange = { voicePitchSemitones = it },
                onVoicePitchCommit = { viewModel.setVoicePitchSemitones(it) },
                onApplyHorrorDocuNoirPreset = {
                    voicePitchSemitones = AudioMasteringPresets.HORROR_DOCU_NOIR_PITCH_SEMITONES
                    viewModel.applyHorrorDocuNoirPreset()
                },
                onApplyExplainerOtherPreset = {
                    voicePitchSemitones = AudioMasteringPresets.EXPLAINER_OTHER_PITCH_SEMITONES
                    viewModel.applyExplainerOtherPreset()
                }
            )

            // 5. BACKGROUND MUSIC & SIDECHAIN SOURCE
            CustomBgmCard(
                selectedBgmMode = settings.bgmSourceMode,
                customBgmName = settings.customBgmName,
                onSelectBgmMode = { viewModel.setBgmSourceMode(it) },
                onImportBgm = { uri -> viewModel.importCustomBgm(uri) },
                onClearBgm = { viewModel.clearCustomBgm() }
            )

            // 5B. CC0 SOUND EFFECTS (FREESOUND APIv2 + CACHE)
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(StudioOutlineSpecular, StudioOutline)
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
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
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
                                    imageVector = Icons.Rounded.GraphicEq,
                                    contentDescription = null,
                                    tint = ForgeMint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text(
                                text = "CC0 Sound Effects",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = ForgeMint.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "${sfxCacheStats.fileCount} Cached",
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeMint,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = freesoundApiKeyInput,
                        onValueChange = { raw ->
                            val clean = cleanInput(raw)
                            freesoundApiKeyInput = clean
                            viewModel.setFreesoundApiKey(clean)
                        },
                        label = { Text("Freesound API Key (CC0 Auto-SFX)") },
                        placeholder = { Text("Optional Freesound APIv2 token") },
                        singleLine = true,
                        visualTransformation = if (showFreesoundKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showFreesoundKey = !showFreesoundKey },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (showFreesoundKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showFreesoundKey) "Hide Freesound key" else "Show Freesound key"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("freesound_api_key_input"),
                        colors = studioTextFieldColors()
                    )

                    Text(
                        text = "Optional: Free key from freesound.org downloads real CC0 SFX. Leave blank to use built-in cinematic horror synth.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioOutlineSpecular.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Offline SFX Cache (tf_sfx/)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val cachedKb = sfxCacheStats.totalBytes / 1024L
                                Text(
                                    text = "${sfxCacheStats.fileCount} file(s) • $cachedKb KB cached",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("sfx_cache_stats_text")
                                )
                            }
                            OutlinedButton(
                                onClick = { viewModel.clearSfxCache() },
                                enabled = sfxCacheStats.fileCount > 0,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("clear_cached_sfx_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Clear Cached SFX",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Clear Cache",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // 5C. DOCUMENTARY & B-ROLL IMAGES (WIKIMEDIA COMMONS + PEXELS API + LOCAL CACHE)
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(StudioOutlineSpecular, StudioOutline)
                    )
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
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
                                    imageVector = Icons.Rounded.Image,
                                    contentDescription = null,
                                    tint = ForgeCyan,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text(
                                text = "Documentary & B-Roll",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = ForgeCyan.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "${imageCacheStats.fileCount} Cached",
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeCyan,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = pexelsApiKeyInput,
                        onValueChange = { raw ->
                            val clean = cleanInput(raw)
                            pexelsApiKeyInput = clean
                            viewModel.setPexelsApiKey(clean)
                        },
                        label = { Text("Pexels API Key (Optional B-Roll Images)") },
                        placeholder = { Text("Optional free API key from pexels.com/api") },
                        singleLine = true,
                        visualTransformation = if (showPexelsKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(
                                onClick = { showPexelsKey = !showPexelsKey },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = if (showPexelsKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showPexelsKey) "Hide Pexels key" else "Show Pexels key"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pexels_api_key_input"),
                        colors = studioTextFieldColors()
                    )

                    Text(
                        text = "Wikimedia Commons photos require no key. Add an optional free Pexels key from pexels.com/api for fallback/explicit B-roll photos.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioOutlineSpecular.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Cached Images (tf_img/)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val cachedImgKb = imageCacheStats.totalBytes / 1024L
                                Text(
                                    text = "${imageCacheStats.fileCount} file(s) • $cachedImgKb KB cached",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("image_cache_stats_text")
                                )
                            }
                            OutlinedButton(
                                onClick = { viewModel.clearImageCache() },
                                enabled = imageCacheStats.fileCount > 0,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("clear_cached_images_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Clear Cached Images",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Clear Cache",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StudioOutlineSpecular.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "Cached Video Clips (tf_vid/)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val cachedVidMb = videoCacheStats.totalBytes / (1024.0 * 1024.0)
                                Text(
                                    text = "${videoCacheStats.clipCount} clip(s) • ${videoCacheStats.frameFileCount} frames • ${String.format(java.util.Locale.US, "%.1f", cachedVidMb)} MB",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("video_cache_stats_text")
                                )
                            }
                            OutlinedButton(
                                onClick = { viewModel.clearVideoCache() },
                                enabled = videoCacheStats.clipCount > 0,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("clear_cached_videos_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Clear Cached Videos",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Clear Cache",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }

            // 6. EDITABLE PRONUNCIATION DICTIONARY
            PronunciationDictionaryCard(
                entries = settings.pronunciationDictionary,
                onUpsertEntry = { orig, spoken -> viewModel.upsertPronunciation(orig, spoken) },
                onDeleteEntry = { orig -> viewModel.deletePronunciation(orig) },
                onResetDefaults = { viewModel.resetPronunciationDictionary() }
            )

            Text(
                text = "TWIS • by Jay Solis",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .testTag("settings_creator_footer")
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }

    if (show3dDoctorDialog) {
        Doctor3dDialog(
            report = settings.doctor3dReport,
            rememberedTier = settings.rememberedDevice3dTier,
            isRunning = isRunning3dDoctor,
            liveStatus = doctor3dLiveStatus,
            onRunDoctor = { tier -> viewModel.run3dDoctor(tierOverride = tier) },
            onDismiss = { show3dDoctorDialog = false }
        )
    }
}

@Composable
private fun DetectionStatusBanner(
    state: DetectionBannerState,
    modifier: Modifier = Modifier
) {
    val accent = if (state.isSuccess) EmeraldSuccess else ForgeCrimson
    Surface(
        color = accent.copy(alpha = 0.14f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (state.isSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = if (state.isSuccess) "Success" else "Error",
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = state.message,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
