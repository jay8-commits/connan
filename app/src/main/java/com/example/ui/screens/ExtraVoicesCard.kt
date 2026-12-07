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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.BuiltInPrompts
import com.example.model.ExtraVoiceSlot
import com.example.model.PhoneTtsVoiceInfo
import com.example.model.TtsProviderType
import com.example.tts.DetectedVoice
import com.example.tts.EdgeTtsConstants
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeGold
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextSecondary

@Composable
fun ExtraCharacterVoicesCard(
    slots: List<ExtraVoiceSlot>,
    activeProvider: TtsProviderType,
    detectedElevenVoices: List<DetectedVoice>,
    phoneVoices: List<PhoneTtsVoiceInfo>,
    testingSlotId: String?,
    onAddOneSlot: () -> Unit,
    onAddThreeSlots: () -> Unit,
    onUpdateLabel: (slotId: String, label: String) -> Unit,
    onUpdateVoice: (slotId: String, provider: TtsProviderType, voice: String) -> Unit,
    onAddSpeakers: (slotId: String, rawSpeakers: String) -> Unit,
    onRemoveSpeaker: (slotId: String, speaker: String) -> Unit,
    onRemoveSlot: (slotId: String) -> Unit,
    onTestSlotVoice: (slotId: String, voice: String) -> Unit,
    modifier: Modifier = Modifier,
    collapsible: Boolean = false,
    initiallyExpanded: Boolean = true
) {
    var expanded by remember(collapsible, initiallyExpanded) {
        mutableStateOf(!collapsible || initiallyExpanded)
    }

    val providerAccent = when (activeProvider) {
        TtsProviderType.ELEVEN_LABS -> ForgeGold
        TtsProviderType.EDGE_VOICE -> ForgeCyan
        TtsProviderType.PHONE_VOICE -> ForgeMint
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeGold.copy(alpha = 0.45f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (collapsible) {
                            Modifier.clickable { expanded = !expanded }
                        } else {
                            Modifier
                        }
                    ),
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
                            .background(ForgeGold.copy(alpha = 0.14f))
                            .border(1.dp, ForgeGold.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.People,
                            contentDescription = "Extra Character Voices",
                            tint = ForgeGold,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = "Extra Character Voices",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = providerAccent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, providerAccent.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = if (slots.isEmpty()) "0 Extra" else "${slots.size} Extra",
                            style = MaterialTheme.typography.labelSmall,
                            color = providerAccent,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    if (collapsible) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "Collapse extra voices" else "Expand extra voices",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Text(
                text = "Add unlimited voices beyond Narrator & Character 2. Matches scene speaker tags (or character label) for ${activeProvider.displayName}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (collapsible) expanded = true
                        onAddOneSlot()
                    },
                    border = BorderStroke(1.dp, ForgeGold.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("add_extra_voice_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add 1 voice slot",
                        tint = ForgeGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "+ Add Voice",
                        color = ForgeGold,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Button(
                    onClick = {
                        if (collapsible) expanded = true
                        onAddThreeSlots()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ForgeGold,
                        contentColor = Color(0xFF07080B)
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("add_three_extra_voices_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add 3 voice slots",
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "+3 Voices",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (slots.isEmpty()) {
                        Surface(
                            color = StudioSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, StudioOutline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("extra_voices_empty_state")
                        ) {
                            Text(
                                text = "Currently using Narrator + Character 2 only. Tap \"+ Add Voice\" to add one by one, or \"+3 Voices\" to create Character 3, 4, and 5 immediately.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        slots.forEachIndexed { index, slot ->
                            key(slot.id) {
                                ExtraVoiceSlotItemCard(
                                    slotNumber = index + 3,
                                    slot = slot,
                                    activeProvider = activeProvider,
                                    accentColor = providerAccent,
                                    detectedElevenVoices = detectedElevenVoices,
                                    phoneVoices = phoneVoices,
                                    isTesting = testingSlotId == slot.id,
                                    onUpdateLabel = { newLabel -> onUpdateLabel(slot.id, newLabel) },
                                    onUpdateVoice = { newVoice ->
                                        onUpdateVoice(slot.id, activeProvider, newVoice)
                                    },
                                    onAddSpeakers = { raw -> onAddSpeakers(slot.id, raw) },
                                    onRemoveSpeaker = { spk -> onRemoveSpeaker(slot.id, spk) },
                                    onRemoveSlot = { onRemoveSlot(slot.id) },
                                    onTestVoice = { currentVoice -> onTestSlotVoice(slot.id, currentVoice) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ExtraVoiceSlotItemCard(
    slotNumber: Int,
    slot: ExtraVoiceSlot,
    activeProvider: TtsProviderType,
    accentColor: Color,
    detectedElevenVoices: List<DetectedVoice>,
    phoneVoices: List<PhoneTtsVoiceInfo>,
    isTesting: Boolean,
    onUpdateLabel: (String) -> Unit,
    onUpdateVoice: (String) -> Unit,
    onAddSpeakers: (String) -> Unit,
    onRemoveSpeaker: (String) -> Unit,
    onRemoveSlot: () -> Unit,
    onTestVoice: (String) -> Unit
) {
    var labelDraft by remember(slot.id) { mutableStateOf(slot.label) }
    var voiceDraft by remember(slot.id, activeProvider) {
        mutableStateOf(slot.effectiveVoiceFor(activeProvider))
    }
    var newSpeakerDraft by remember(slot.id) { mutableStateOf("") }
    var pickerExpanded by remember(slot.id, activeProvider) { mutableStateOf(false) }

    LaunchedEffect(slot.label) {
        if (labelDraft != slot.label && slot.label.isNotBlank()) {
            labelDraft = slot.label
        }
    }
    val externalVoice = slot.effectiveVoiceFor(activeProvider)
    LaunchedEffect(externalVoice) {
        if (voiceDraft != externalVoice) {
            voiceDraft = externalVoice
        }
    }

    Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, StudioOutlineSpecular.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("extra_voice_slot_card_${slot.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = accentColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "#$slotNumber",
                        style = MaterialTheme.typography.labelMedium,
                        color = accentColor,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }

                OutlinedTextField(
                    value = labelDraft,
                    onValueChange = { raw ->
                        val cleaned = raw.replace("\r", "").replace("\n", "")
                        labelDraft = cleaned
                        if (cleaned.isNotBlank()) {
                            onUpdateLabel(cleaned.trim())
                        }
                    },
                    label = { Text("Character Name") },
                    placeholder = { Text("Character $slotNumber") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("extra_voice_label_input_${slot.id}"),
                    colors = studioTextFieldColors()
                )

                IconButton(
                    onClick = onRemoveSlot,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("remove_extra_voice_slot_${slot.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = "Remove ${slot.label}",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            when (activeProvider) {
                TtsProviderType.ELEVEN_LABS -> {
                    val voiceOptions = remember(detectedElevenVoices) {
                        if (detectedElevenVoices.isNotEmpty()) {
                            detectedElevenVoices
                        } else {
                            BuiltInPrompts.VOICE_PRESETS.map {
                                DetectedVoice(voiceId = it.id, name = it.name, category = it.tag)
                            }
                        }
                    }
                    val selectedMatch = voiceOptions.firstOrNull { it.voiceId == voiceDraft }
                    ExposedDropdownMenuBox(
                        expanded = pickerExpanded,
                        onExpandedChange = { pickerExpanded = !pickerExpanded },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = selectedMatch?.let { "${it.name} (${it.category})" }
                                ?: voiceDraft.ifBlank { "Pick or paste voice ID below" },
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("ElevenLabs Voice Picker") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = pickerExpanded)
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .testTag("extra_eleven_picker_${slot.id}"),
                            colors = studioTextFieldColors()
                        )
                        ExposedDropdownMenu(
                            expanded = pickerExpanded,
                            onDismissRequest = { pickerExpanded = false }
                        ) {
                            voiceOptions.forEach { voice ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "${voice.name} (${voice.category})",
                                            fontWeight = if (voice.voiceId == voiceDraft) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        voiceDraft = voice.voiceId
                                        onUpdateVoice(voice.voiceId)
                                        pickerExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = voiceDraft,
                        onValueChange = { raw ->
                            val clean = raw.replace("\r", "").replace("\n", "").trim()
                            voiceDraft = clean
                            onUpdateVoice(clean)
                        },
                        label = { Text("ElevenLabs Voice ID") },
                        placeholder = { Text("Paste voice ID") },
                        singleLine = true,
                        leadingIcon = {
                            Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = ForgeAmber)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("extra_eleven_voice_input_${slot.id}"),
                        colors = studioTextFieldColors()
                    )
                }

                TtsProviderType.EDGE_VOICE -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        EdgeTtsConstants.PRESET_VOICES.forEach { preset ->
                            val active = voiceDraft.equals(preset.voiceId, ignoreCase = true)
                            FilterChip(
                                selected = active,
                                onClick = {
                                    voiceDraft = preset.voiceId
                                    onUpdateVoice(preset.voiceId)
                                },
                                label = {
                                    Text(
                                        text = preset.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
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
                        value = voiceDraft,
                        onValueChange = { raw ->
                            val clean = raw.replace("\r", "").replace("\n", "").trim()
                            voiceDraft = clean
                            onUpdateVoice(clean)
                        },
                        label = { Text("Edge Neural Voice Name") },
                        placeholder = { Text(EdgeTtsConstants.DEFAULT_SECONDARY_VOICE) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("extra_edge_voice_input_${slot.id}"),
                        colors = studioTextFieldColors()
                    )
                }

                TtsProviderType.PHONE_VOICE -> {
                    if (phoneVoices.isEmpty()) {
                        Text(
                            text = "No Filipino offline voices scanned yet — tap Scan in Phone Voice Settings above.",
                            style = MaterialTheme.typography.labelSmall,
                            color = ForgeAmber
                        )
                    } else {
                        val activePhone = phoneVoices.firstOrNull {
                            it.name.equals(voiceDraft, ignoreCase = true)
                        }
                        ExposedDropdownMenuBox(
                            expanded = pickerExpanded,
                            onExpandedChange = { pickerExpanded = !pickerExpanded },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = activePhone?.label ?: "Select offline voice",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Phone Voice (Offline)") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(expanded = pickerExpanded)
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                    .testTag("extra_phone_picker_${slot.id}"),
                                colors = studioTextFieldColors()
                            )
                            ExposedDropdownMenu(
                                expanded = pickerExpanded,
                                onDismissRequest = { pickerExpanded = false }
                            ) {
                                phoneVoices.forEach { voice ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = voice.label,
                                                fontWeight = if (voice.name == activePhone?.name) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        onClick = {
                                            voiceDraft = voice.name
                                            onUpdateVoice(voice.name)
                                            pickerExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Speaker tags in script (also matches \"${slot.label}\"):",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newSpeakerDraft,
                        onValueChange = { newSpeakerDraft = it.replace("\r", "").replace("\n", "") },
                        label = { Text("Add speaker tag(s)") },
                        placeholder = { Text("e.g. mayor, boss, nanay") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("extra_speaker_input_${slot.id}"),
                        colors = studioTextFieldColors()
                    )
                    Button(
                        onClick = {
                            val clean = newSpeakerDraft.trim()
                            if (clean.isNotEmpty()) {
                                onAddSpeakers(clean)
                                newSpeakerDraft = ""
                            }
                        },
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("add_extra_speaker_button_${slot.id}")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add speaker tag")
                    }
                }

                if (slot.speakerNames.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        slot.speakerNames.forEach { spk ->
                            InputChip(
                                selected = true,
                                onClick = { onRemoveSpeaker(spk) },
                                label = {
                                    Text(
                                        text = spk,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove speaker $spk",
                                        modifier = Modifier.size(14.dp)
                                    )
                                },
                                colors = InputChipDefaults.inputChipColors(
                                    selectedContainerColor = accentColor.copy(alpha = 0.16f),
                                    selectedLabelColor = accentColor,
                                    selectedTrailingIconColor = accentColor
                                ),
                                modifier = Modifier.testTag("extra_speaker_chip_${slot.id}_$spk")
                            )
                        }
                    }
                }
            }

            TestVoiceButton(
                isTesting = isTesting,
                accentColor = accentColor,
                onClick = { onTestVoice(voiceDraft) },
                testTag = "test_extra_voice_button_${slot.id}"
            )
        }
    }
}
