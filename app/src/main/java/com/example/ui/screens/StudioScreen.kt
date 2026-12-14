package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BuiltInPrompts
import com.example.data.MediaVaultEntry
import com.example.script.DirectStoryboardParser
import com.example.model.BgmSourceMode
import com.example.model.PipelineStep
import com.example.model.SceneMediaType
import com.example.model.SceneVideoAttachment
import com.example.model.TtsProviderType
import com.example.model.VideoAspectRatio
import com.example.render.Safe3dSupport
import com.example.tts.ImageAssetRepository
import com.example.ui.theme.BrushedGoldGradientBrush
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeGold
import com.example.ui.theme.ForgeGoldDeep
import com.example.ui.theme.ForgeGoldLight
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.ObsidianSpecularBorderBrush
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceHighlight
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.MainViewModel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun StudioScreen(
    viewModel: MainViewModel,
    onOpenVideosTab: () -> Unit,
    onOpenSettingsTab: () -> Unit = {},
    onOpenPreviewTab: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val directScriptText by viewModel.directScriptText.collectAsStateWithLifecycle()
    val aspectRatio by viewModel.aspectRatio.collectAsStateWithLifecycle()
    val selectedStyle by viewModel.selectedStyle.collectAsStateWithLifecycle()
    val stagedRenderQueue by viewModel.stagedRenderQueue.collectAsStateWithLifecycle()
    val availableCheckpoint by viewModel.availableCheckpoint.collectAsStateWithLifecycle()
    val isRunning3dDoctor by viewModel.isRunning3dDoctor.collectAsStateWithLifecycle()
    val doctor3dLiveStatus by viewModel.doctor3dLiveStatus.collectAsStateWithLifecycle()
    val glbModels by viewModel.glbModels.collectAsStateWithLifecycle()
    val extractingSceneVideoId by viewModel.extractingSceneVideoId.collectAsStateWithLifecycle()
    val mediaVaultEntries by viewModel.mediaVaultEntries.collectAsStateWithLifecycle()
    val isImportingVaultMedia by viewModel.isImportingVaultMedia.collectAsStateWithLifecycle()
    val detectedVoices by viewModel.detectedVoices.collectAsStateWithLifecycle()
    val phoneVoices by viewModel.phoneVoices.collectAsStateWithLifecycle()
    val testingVoiceSlotId by viewModel.testingVoiceSlotId.collectAsStateWithLifecycle()
    var show3dDoctorDialog by remember { mutableStateOf(false) }
    var targetSceneVideoId by remember { mutableIntStateOf(1) }

    val static3dReport = remember(directScriptText, glbModels) {
        viewModel.inspectStatic3dHtml(directScriptText)
    }
    val resolved3dTier = remember(settings.safe3dMode, settings.doctor3dReport, settings.rememberedDevice3dTier) {
        Safe3dSupport.resolveEffective3dTier(
            mode = settings.safe3dMode,
            doctorReport = settings.doctor3dReport,
            rememberedDeviceTier = settings.rememberedDevice3dTier
        )
    }

    var voiceInput by remember(settings.selectedVoiceId) {
        mutableStateOf(settings.selectedVoiceId)
    }
    var voiceCatInput by remember(settings.secondaryVoiceId) {
        mutableStateOf(settings.secondaryVoiceId)
    }

    val directScriptLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.importDirectScriptFile(uri)
            }
        }
    )

    val sceneMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.attachSceneMediaClip(targetSceneVideoId, uri)
            }
        }
    )

    val vaultBulkMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
        onResult = { uris ->
            if (uris.isNotEmpty()) {
                viewModel.importBulkMediaToVault(uris)
            }
        }
    )

    val bgmLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) viewModel.importCustomBgm(uri)
        }
    )

    val scrollState = rememberScrollState()
    val coroutineScope = rememberCoroutineScope()
    var activeStep by rememberSaveable { mutableIntStateOf(0) }
    var mediaVaultExpanded by rememberSaveable { mutableStateOf(true) }
    var sceneClipsExpanded by rememberSaveable { mutableStateOf(false) }
    var masterAudioExpanded by rememberSaveable { mutableStateOf(false) }

    var scriptSectionY by remember { mutableIntStateOf(0) }
    var mediaAudioSectionY by remember { mutableIntStateOf(0) }
    var exportSectionY by remember { mutableIntStateOf(0) }

    fun handleAutoPasteFromClipboard() {
        val sysClipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val sysClipText = sysClipboard?.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
        val composeClipText = clipboardManager.getText()?.text
        val pasted = sysClipText?.takeIf { it.isNotBlank() } ?: composeClipText?.takeIf { it.isNotBlank() }
        if (!pasted.isNullOrBlank()) {
            viewModel.updateDirectScriptText(pasted)
            viewModel.notifyMessage("Auto-pasted ${pasted.length} chars from clipboard")
        } else {
            viewModel.notifyMessage("Clipboard is empty — copy HTML or script first")
        }
    }

    fun triggerGenerate() {
        viewModel.startGeneration(voiceIdDraft = voiceInput, voiceIdCatDraft = voiceCatInput)
    }

    val activePlusQueued = if (progress.isRunning) {
        1 + progress.queuedBatchCount
    } else {
        stagedRenderQueue.size
    }
    val maxQueue = com.example.service.VideoGenerationService.MAX_BATCH_QUEUE_SIZE

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioObsidian)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Studio Header Banner
                StudioTopHeader(aspectRatio = aspectRatio)

                // Sleek 3-Step Pill Bar (01 Script | 02 Media & Audio | 03 Export)
                StudioStepPillBar(
                    selectedStep = activeStep,
                    onSelectStep = { step ->
                        activeStep = step
                        coroutineScope.launch {
                            when (step) {
                                0 -> scrollState.animateScrollTo(scriptSectionY.coerceAtLeast(0))
                                1 -> {
                                    sceneClipsExpanded = true
                                    scrollState.animateScrollTo(mediaAudioSectionY.coerceAtLeast(0))
                                }
                                2 -> scrollState.animateScrollTo(exportSectionY.coerceAtLeast(0))
                            }
                        }
                    }
                )

                // STEP 01: Direct Storyboard Card + 1-Tap Auto-Paste Toolbar
                Box(
                    modifier = Modifier.onGloballyPositioned { coords ->
                        scriptSectionY = coords.positionInParent().y.roundToInt()
                    }
                ) {
                    DirectScriptInputCard(
                        scriptText = directScriptText,
                        aspectRatio = aspectRatio,
                        onScriptChange = { viewModel.updateDirectScriptText(it) },
                        onImportFile = {
                            directScriptLauncher.launch(
                                arrayOf("text/html", "image/svg+xml", "application/json", "text/plain", "*/*")
                            )
                        },
                        onAutoPaste = ::handleAutoPasteFromClipboard,
                        onOpenPreview = onOpenPreviewTab,
                        onClear = { viewModel.updateDirectScriptText("") }
                    )
                }

                // STEP 02: Media & Audio Accordions
                val detectedSceneIds = remember(directScriptText, selectedStyle) {
                    if (directScriptText.isBlank()) {
                        listOf(1, 2, 3, 4)
                    } else {
                        runCatching {
                            DirectStoryboardParser.parse(directScriptText, selectedStyle)
                                .scenes
                                .mapIndexed { idx, s -> s.sceneId.takeIf { it > 0 } ?: (idx + 1) }
                                .distinct()
                                .ifEmpty { listOf(1, 2, 3, 4) }
                        }.getOrElse { listOf(1, 2, 3, 4) }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            mediaAudioSectionY = coords.positionInParent().y.roundToInt()
                        },
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MediaVaultAccordionCard(
                        expanded = mediaVaultExpanded || isImportingVaultMedia,
                        onToggleExpand = { mediaVaultExpanded = !mediaVaultExpanded },
                        vaultEntries = mediaVaultEntries,
                        isImporting = isImportingVaultMedia,
                        onBulkImportClick = {
                            vaultBulkMediaLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onCopyFilename = { fileName ->
                            clipboardManager.setText(AnnotatedString(fileName))
                            viewModel.notifyMessage("Copied filename '$fileName'")
                        },
                        onDeleteFile = { fileName ->
                            viewModel.deleteVaultMediaFile(fileName)
                        },
                        onClearVault = { viewModel.clearMediaVault() }
                    )

                    SceneClipsAccordionCard(
                        expanded = sceneClipsExpanded || extractingSceneVideoId != null,
                        onToggleExpand = { sceneClipsExpanded = !sceneClipsExpanded },
                        detectedSceneIds = detectedSceneIds,
                        selectedSceneId = targetSceneVideoId,
                        onSelectSceneId = { targetSceneVideoId = it.coerceAtLeast(1) },
                        attachedClips = settings.sceneVideoClips,
                        extractingSceneId = extractingSceneVideoId,
                        onAttachClipClick = {
                            sceneMediaLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        onRemoveClip = { viewModel.removeSceneVideoClip(it) },
                        onClearAll = { viewModel.clearSceneVideoClips() }
                    )

                    MasterAudioBgmAccordionCard(
                        expanded = masterAudioExpanded,
                        onToggleExpand = { masterAudioExpanded = !masterAudioExpanded },
                        selectedBgmMode = settings.bgmSourceMode,
                        customBgmName = settings.customBgmName,
                        onSelectBgmMode = { viewModel.setBgmSourceMode(it) },
                        onImportBgm = { bgmLauncher.launch(arrayOf("audio/*")) },
                        onClearBgm = { viewModel.clearCustomBgm() }
                    )
                }

                if (static3dReport.isWebGl) {
                    Static3dHtmlCheckCard(
                        staticReport = static3dReport,
                        activeTier = resolved3dTier,
                        lastScanResult = progress.last3dScanResult,
                        onOpen3dDoctor = { show3dDoctorDialog = true }
                    )
                }

                // STEP 03: Export Format, Quality & Voice Routing
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, ObsidianSpecularBorderBrush),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.onGloballyPositioned { coords ->
                        exportSectionY = coords.positionInParent().y.roundToInt()
                    }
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
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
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
                                        imageVector = Icons.Rounded.Tune,
                                        contentDescription = null,
                                        tint = ForgeGold,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Column {
                                    Text(
                                        text = "Export Format & Voices",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Aspect ratio, quality & ${settings.ttsProvider.displayName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Surface(
                                onClick = onOpenSettingsTab,
                                color = ForgeGold.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, ForgeGold.copy(alpha = 0.45f)),
                                modifier = Modifier.testTag("studio_active_provider_badge")
                            ) {
                                Text(
                                    text = settings.ttsProvider.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForgeGold,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }

                        // Aspect Ratio Switcher (9:16, 16:9, 4:3, 3:4)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Video Aspect Ratio",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextSecondary
                            )
                            VideoAspectRatio.entries.chunked(2).forEach { rowOptions ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowOptions.forEach { ratioOption ->
                                        val selected = aspectRatio == ratioOption
                                        val accent = when (ratioOption) {
                                            VideoAspectRatio.PORTRAIT_9_16 -> ForgeGold
                                            VideoAspectRatio.LANDSCAPE_16_9 -> ForgeCyan
                                            VideoAspectRatio.CLASSIC_4_3 -> ForgeMint
                                            VideoAspectRatio.PORTRAIT_3_4 -> ForgeCoral
                                        }
                                        val tag = when (ratioOption) {
                                            VideoAspectRatio.PORTRAIT_9_16 -> "aspect_ratio_9_16"
                                            VideoAspectRatio.LANDSCAPE_16_9 -> "aspect_ratio_16_9"
                                            VideoAspectRatio.CLASSIC_4_3 -> "aspect_ratio_4_3"
                                            VideoAspectRatio.PORTRAIT_3_4 -> "aspect_ratio_3_4"
                                        }
                                        val subtitleRole = when (ratioOption) {
                                            VideoAspectRatio.PORTRAIT_9_16 -> "Shorts / Reels"
                                            VideoAspectRatio.LANDSCAPE_16_9 -> "Widescreen"
                                            VideoAspectRatio.CLASSIC_4_3 -> "Classic"
                                            VideoAspectRatio.PORTRAIT_3_4 -> "Portrait"
                                        }
                                        Surface(
                                            onClick = { viewModel.selectAspectRatio(ratioOption) },
                                            color = if (selected) accent.copy(alpha = 0.14f) else StudioSurfaceElevated,
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(
                                                width = if (selected) 1.5.dp else 1.dp,
                                                color = if (selected) accent.copy(alpha = 0.85f) else StudioOutlineSpecular.copy(alpha = 0.6f)
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 56.dp)
                                                .testTag(tag)
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally
                                            ) {
                                                Text(
                                                    text = "${ratioOption.ratioKey} • $subtitleRole",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${ratioOption.width}x${ratioOption.height}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (selected) accent.copy(alpha = 0.9f) else TextSecondary,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        CompactQualityAndCaptionControls(
                            selectedQuality = settings.videoQuality,
                            selectedCaptionStyle = settings.captionStyle,
                            burnCaptionsEnabled = settings.burnCaptionsEnabled,
                            exportSrtEnabled = settings.exportSrtFileEnabled,
                            onSelectQuality = { viewModel.setVideoQuality(it) },
                            onSelectCaptionStyle = { viewModel.setCaptionStyle(it) },
                            onToggleBurnCaptions = { viewModel.setBurnCaptionsEnabled(it) },
                            onToggleExportSrt = { viewModel.setExportSrtFileEnabled(it) }
                        )

                        if (settings.ttsProvider == TtsProviderType.ELEVEN_LABS) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                BuiltInPrompts.VOICE_PRESETS.forEach { preset ->
                                    val active = voiceInput == preset.id
                                    FilterChip(
                                        selected = active,
                                        onClick = {
                                            voiceInput = preset.id
                                            viewModel.selectVoiceId(preset.id)
                                        },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ForgeGold.copy(alpha = 0.18f),
                                            selectedLabelColor = ForgeGold
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = active,
                                            borderColor = StudioOutlineSpecular.copy(alpha = 0.6f),
                                            selectedBorderColor = ForgeGold.copy(alpha = 0.7f)
                                        ),
                                        label = {
                                            Text(
                                                text = "${preset.name} • ${preset.tag}",
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = voiceInput,
                                onValueChange = { raw ->
                                    val clean = raw.replace("\r", "").replace("\n", "").trim()
                                    voiceInput = clean
                                    viewModel.selectVoiceId(clean)
                                },
                                label = { Text("Primary Voice ID (Narrator / Character 1)") },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(Icons.Rounded.GraphicEq, contentDescription = "Primary Voice ID")
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("voice_id_input"),
                                colors = studioTextFieldColors()
                            )
                            OutlinedTextField(
                                value = voiceCatInput,
                                onValueChange = { raw ->
                                    val clean = raw.replace("\r", "").replace("\n", "").trim()
                                    voiceCatInput = clean
                                    viewModel.setSecondaryVoiceId(clean)
                                },
                                label = { Text("Secondary Voice ID (Character 2 — Optional)") },
                                placeholder = {
                                    Text("Used for: ${settings.secondarySpeakerNames.joinToString(", ").ifBlank { "cat" }}")
                                },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(Icons.Rounded.GraphicEq, contentDescription = "Secondary Voice ID")
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("voice_id_cat_input"),
                                colors = studioTextFieldColors()
                            )
                        } else {
                            val primarySummary = if (settings.ttsProvider == TtsProviderType.EDGE_VOICE) {
                                settings.effectiveEdgePrimaryVoice
                            } else {
                                settings.effectivePhonePrimaryVoice.ifBlank { "Auto Filipino Voice" }
                            }
                            val secondarySummary = if (settings.ttsProvider == TtsProviderType.EDGE_VOICE) {
                                settings.effectiveEdgeSecondaryVoice
                            } else {
                                settings.effectivePhoneSecondaryVoice.ifBlank { "Same as primary" }
                            }
                            Surface(
                                color = StudioSurfaceElevated,
                                shape = RoundedCornerShape(12.dp),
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
                                            .padding(end = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "Primary: $primarySummary",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "Secondary: $secondarySummary",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    TextButton(onClick = onOpenSettingsTab) {
                                        Text(
                                            text = "Configure",
                                            color = ForgeGold,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        ExtraCharacterVoicesCard(
                            slots = settings.extraVoiceSlots,
                            activeProvider = settings.ttsProvider,
                            detectedElevenVoices = detectedVoices,
                            phoneVoices = phoneVoices,
                            testingSlotId = testingVoiceSlotId,
                            collapsible = true,
                            initiallyExpanded = false,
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
                                    speedOverride = settings.narrationSpeed,
                                    slotKeyOverride = slotId
                                )
                            }
                        )
                    }
                }

                if (availableCheckpoint != null && !progress.isRunning) {
                    ResumeCheckpointCard(
                        checkpoint = availableCheckpoint!!,
                        onResume = { viewModel.resumeRender() },
                        onDiscard = { viewModel.discardCheckpoint() }
                    )
                }

                if (stagedRenderQueue.isNotEmpty() && !progress.isRunning) {
                    BatchQueuePreviewCard(
                        items = stagedRenderQueue,
                        maxCount = maxQueue,
                        onRemove = { id -> viewModel.removeQueuedRenderItem(id) },
                        onClear = { viewModel.clearRenderQueue() }
                    )
                }

                // Live Step-by-Step Progress Card
                if (progress.step != PipelineStep.IDLE) {
                    PipelineProgressCard(
                        progress = progress,
                        canResumeFromCheckpoint = availableCheckpoint != null,
                        onOpenVideos = onOpenVideosTab,
                        onOpenSettingsTab = onOpenSettingsTab,
                        onResumeRender = { viewModel.resumeRender() },
                        onCopyLog = {
                            clipboardManager.setText(AnnotatedString(viewModel.buildDiagnosticLogText()))
                            viewModel.notifyMessage("Copied diagnostic log (no API keys included)")
                        }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        // Pinned Elevated Floating Frosted-Glass Action Dock
        FloatingStudioActionDock(
            isRunning = progress.isRunning,
            stagedQueueCount = stagedRenderQueue.size,
            activePlusQueued = activePlusQueued,
            maxQueue = maxQueue,
            currentBatchIndex = progress.currentBatchIndex,
            totalBatchCount = progress.totalBatchCount,
            onGenerateClick = ::triggerGenerate,
            onQueueClick = {
                viewModel.addToRenderQueue(voiceIdDraft = voiceInput, voiceIdCatDraft = voiceCatInput)
            },
            onCancelClick = { viewModel.cancelGeneration() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )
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
private fun FloatingStudioActionDock(
    isRunning: Boolean,
    stagedQueueCount: Int,
    activePlusQueued: Int,
    maxQueue: Int,
    currentBatchIndex: Int,
    totalBatchCount: Int,
    onGenerateClick: () -> Unit,
    onQueueClick: () -> Unit,
    onCancelClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = Color(0xEB11141C),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeGold.copy(alpha = 0.42f), StudioOutlineSpecular)
            )
        ),
        shadowElevation = 14.dp,
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 640.dp)
            .testTag("studio_floating_action_dock")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!isRunning) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(BrushedGoldGradientBrush)
                        .border(
                            width = 1.dp,
                            color = ForgeGoldLight.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(15.dp)
                        )
                        .clickable { onGenerateClick() }
                        .testTag("generate_video_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MovieCreation,
                            contentDescription = "Generate Video",
                            tint = StudioObsidian,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (stagedQueueCount > 0) {
                                "Render Batch ($stagedQueueCount)"
                            } else {
                                "Generate Video"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = StudioObsidian,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = onQueueClick,
                    enabled = stagedQueueCount < maxQueue,
                    border = BorderStroke(1.2.dp, StudioOutlineSpecular),
                    shape = RoundedCornerShape(15.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .height(52.dp)
                        .testTag("add_to_queue_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QueuePlayNext,
                        contentDescription = "Queue",
                        tint = ForgeGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (stagedQueueCount == 0) "Queue" else "Queue ($stagedQueueCount)",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color(0xFFF4F6FA),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else {
                OutlinedButton(
                    onClick = onCancelClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("cancel_render_button"),
                    shape = RoundedCornerShape(15.dp),
                    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (totalBatchCount > 1) {
                            "Cancel Batch ($currentBatchIndex/$totalBatchCount)"
                        } else {
                            "Cancel Render"
                        },
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onQueueClick,
                    enabled = activePlusQueued < maxQueue,
                    shape = RoundedCornerShape(15.dp),
                    border = BorderStroke(1.2.dp, ForgeGold.copy(alpha = 0.7f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .height(50.dp)
                        .testTag("add_to_queue_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QueuePlayNext,
                        contentDescription = "Add to Queue",
                        tint = ForgeGold,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Queue ($activePlusQueued/$maxQueue)",
                        style = MaterialTheme.typography.labelLarge,
                        color = ForgeGold,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun StudioStepPillBar(
    selectedStep: Int,
    onSelectStep: (Int) -> Unit
) {
    val steps = listOf(
        0 to "01 Script",
        1 to "02 Media & Audio",
        2 to "03 Export"
    )
    Surface(
        color = StudioSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, ObsidianSpecularBorderBrush),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("studio_step_pill_bar")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            steps.forEach { (idx, label) ->
                val active = selectedStep == idx
                Surface(
                    onClick = { onSelectStep(idx) },
                    color = if (active) ForgeGold.copy(alpha = 0.16f) else Color.Transparent,
                    shape = RoundedCornerShape(12.dp),
                    border = if (active) BorderStroke(1.dp, ForgeGold.copy(alpha = 0.55f)) else null,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp)
                        .testTag("studio_step_pill_$idx")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) ForgeGold else TextSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudioTopHeader(aspectRatio: VideoAspectRatio) {
    val resolutionBadge = "${aspectRatio.shortLabel} • 1080P"
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF141822), Color(0xFF0E1118), Color(0xFF171411))
                )
            )
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(ForgeGold.copy(alpha = 0.20f), Color.Transparent),
                        center = Offset(size.width * 0.12f, size.height * 0.20f),
                        radius = size.width * 0.45f
                    ),
                    center = Offset(size.width * 0.12f, size.height * 0.20f),
                    radius = size.width * 0.45f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(ForgeGoldLight.copy(alpha = 0.10f), Color.Transparent),
                        center = Offset(size.width * 0.90f, size.height * 0.80f),
                        radius = size.width * 0.4f
                    ),
                    center = Offset(size.width * 0.90f, size.height * 0.80f),
                    radius = size.width * 0.4f
                )
            }
            .border(
                width = 1.dp,
                brush = ObsidianSpecularBorderBrush,
                shape = RoundedCornerShape(22.dp)
            )
            .padding(horizontal = 14.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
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
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(BrushedGoldGradientBrush)
                        .border(1.dp, ForgeGoldLight.copy(alpha = 0.55f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "TWIS Studio Emblem",
                        tint = StudioObsidian,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "TWIS",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 21.sp,
                                letterSpacing = 1.1.sp
                            ),
                            fontWeight = FontWeight.Bold,
                            color = ForgeGold,
                            maxLines = 1,
                            softWrap = false
                        )
                        Surface(
                            color = Color.White.copy(alpha = 0.06f),
                            shape = CircleShape,
                            border = BorderStroke(0.75.dp, StudioOutlineSpecular)
                        ) {
                            Text(
                                text = "by Jay Solis",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = TextSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .testTag("creator_credit_badge")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${aspectRatio.width}x${aspectRatio.height} • 30fps Pro Engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                color = ForgeGold.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, ForgeGold.copy(alpha = 0.5f))
            ) {
                Text(
                    text = resolutionBadge,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = ForgeGold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("header_resolution_badge")
                )
            }
        }
    }
}

@Composable
private fun DirectScriptInputCard(
    scriptText: String,
    aspectRatio: VideoAspectRatio,
    onScriptChange: (String) -> Unit,
    onImportFile: () -> Unit,
    onAutoPaste: () -> Unit,
    onOpenPreview: () -> Unit,
    onClear: () -> Unit
) {
    val summary = remember(scriptText) {
        if (scriptText.isBlank()) "Ready" else DirectStoryboardParser.estimatePreviewSummary(scriptText)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, ObsidianSpecularBorderBrush),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("direct_script_card")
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
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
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
                            imageVector = Icons.Rounded.Code,
                            contentDescription = "Direct Storyboard Input",
                            tint = ForgeGold,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = "Direct Storyboard",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = ForgeMint.copy(alpha = 0.14f),
                    shape = CircleShape,
                    border = BorderStroke(0.8.dp, ForgeMint.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeMint,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            // 1-Tap Toolbar: Import HTML | Auto-Paste (Gold) | Clear
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onImportFile,
                    border = BorderStroke(1.dp, StudioOutlineSpecular),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("import_direct_script_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = "Import HTML, SVG, JSON, or TXT file",
                        tint = ForgeCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Import HTML",
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFFF4F6FA),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                OutlinedButton(
                    onClick = onAutoPaste,
                    border = BorderStroke(1.2.dp, ForgeGold.copy(alpha = 0.85f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = ForgeGold.copy(alpha = 0.14f),
                        contentColor = ForgeGold
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("auto_paste_script_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = "Auto-Paste from clipboard",
                        tint = ForgeGold,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Auto-Paste",
                        style = MaterialTheme.typography.labelMedium,
                        color = ForgeGold,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                OutlinedButton(
                    onClick = onClear,
                    enabled = scriptText.isNotEmpty(),
                    border = BorderStroke(
                        1.dp,
                        if (scriptText.isNotEmpty()) StudioOutlineSpecular else StudioOutline
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("clear_direct_script_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear script",
                        tint = if (scriptText.isNotEmpty()) TextSecondary else TextMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (scriptText.isNotEmpty()) TextSecondary else TextMuted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            OutlinedTextField(
                value = scriptText,
                onValueChange = onScriptChange,
                label = { Text("JSON, Raw HTML/SVG, or Plain Script") },
                placeholder = {
                    Text("Tap Auto-Paste or paste <!DOCTYPE html>/<svg>, {\"scenes\": [...]} JSON, or plain narration script...")
                },
                minLines = 6,
                maxLines = 12,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("direct_script_input"),
                colors = studioTextFieldColors()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenPreview,
                    enabled = scriptText.isNotBlank(),
                    border = BorderStroke(
                        1.dp,
                        if (scriptText.isNotBlank()) ForgeGold.copy(alpha = 0.7f) else StudioOutlineSpecular.copy(alpha = 0.5f)
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_preview_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Slideshow,
                        contentDescription = "Preview storyboard",
                        tint = if (scriptText.isNotBlank()) ForgeGold else TextSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Preview (${aspectRatio.shortLabel})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (scriptText.isNotBlank()) ForgeGold else TextSecondary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaVaultAccordionCard(
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    vaultEntries: List<MediaVaultEntry>,
    isImporting: Boolean,
    onBulkImportClick: () -> Unit,
    onCopyFilename: (String) -> Unit,
    onDeleteFile: (String) -> Unit,
    onClearVault: () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "mediaVaultChevron"
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, ObsidianSpecularBorderBrush),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("media_vault_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand() }
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("accordion_media_vault"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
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
                            imageVector = Icons.Rounded.Collections,
                            contentDescription = "Media Vault",
                            tint = ForgeGold,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Media Vault (By Filename)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Bulk store photos & videos — keeps exact names",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = if (vaultEntries.isNotEmpty()) ForgeGold.copy(alpha = 0.14f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            0.8.dp,
                            if (vaultEntries.isNotEmpty()) ForgeGold.copy(alpha = 0.45f) else StudioOutlineSpecular
                        )
                    ) {
                        Text(
                            text = if (vaultEntries.isEmpty()) "Empty" else "${vaultEntries.size} Files",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (vaultEntries.isNotEmpty()) ForgeGold else TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse Media Vault" else "Expand Media Vault",
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(chevronRotation)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(0.8.dp, StudioOutlineSpecular.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Script pulls exact files: JSON \"media\": \"clip.mp4\"  •  Text [media: photo.jpg]  •  HTML tf_media/photo.jpg",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }

                    OutlinedButton(
                        onClick = onBulkImportClick,
                        enabled = !isImporting,
                        border = BorderStroke(1.dp, ForgeGold.copy(alpha = 0.72f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = ForgeGold.copy(alpha = 0.09f),
                            contentColor = ForgeGold
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("vault_bulk_import_button")
                    ) {
                        if (isImporting) {
                            CircularProgressIndicator(
                                color = ForgeGold,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Importing to Media Vault...",
                                style = MaterialTheme.typography.labelLarge,
                                color = ForgeGold,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Collections,
                                contentDescription = "Import Bulk Videos and Photos to Media Vault",
                                tint = ForgeGold,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Import Bulk Videos & Photos (Keep Filenames)",
                                style = MaterialTheme.typography.labelLarge,
                                color = ForgeGold,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (vaultEntries.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            vaultEntries.forEachIndexed { idx, entry ->
                                val isPhoto = entry.mediaType == SceneMediaType.IMAGE
                                val badgeColor = if (isPhoto) ForgeGold else ForgeCyan
                                Surface(
                                    color = StudioSurfaceElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, StudioOutlineSpecular.copy(alpha = 0.55f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            color = badgeColor.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(0.6.dp, badgeColor.copy(alpha = 0.4f))
                                        ) {
                                            Text(
                                                text = if (isPhoto) "PHOTO" else "VIDEO",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = badgeColor,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = entry.fileName,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = ImageAssetRepository.formatBytes(entry.fileSizeBytes),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        IconButton(
                                            onClick = { onCopyFilename(entry.fileName) },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("copy_vault_file_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.ContentCopy,
                                                contentDescription = "Copy filename ${entry.fileName}",
                                                tint = ForgeGold,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteFile(entry.fileName) },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("delete_vault_file_$idx")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete ${entry.fileName} from Media Vault",
                                                tint = TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = onClearVault,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("clear_media_vault_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Clear Media Vault",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Clear Vault", color = TextSecondary, maxLines = 1, softWrap = false)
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
private fun SceneClipsAccordionCard(
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    detectedSceneIds: List<Int>,
    selectedSceneId: Int,
    onSelectSceneId: (Int) -> Unit,
    attachedClips: List<SceneVideoAttachment>,
    extractingSceneId: Int?,
    onAttachClipClick: () -> Unit,
    onRemoveClip: (Int) -> Unit,
    onClearAll: () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "sceneClipsChevron"
    )
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, ObsidianSpecularBorderBrush),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scene_video_attachments_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand() }
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("accordion_scene_clips"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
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
                            imageVector = Icons.Rounded.Videocam,
                            contentDescription = "Per-Scene Override",
                            tint = ForgeCyan,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Per-Scene Override (Optional)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Optional manual pin per Scene # (overrides script)",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = if (attachedClips.isNotEmpty()) ForgeCyan.copy(alpha = 0.14f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            0.8.dp,
                            if (attachedClips.isNotEmpty()) ForgeCyan.copy(alpha = 0.4f) else StudioOutlineSpecular
                        )
                    ) {
                        Text(
                            text = if (attachedClips.isEmpty()) "0 Overrides" else "${attachedClips.size} Pinned",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (attachedClips.isNotEmpty()) ForgeCyan else TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse Per-Scene Override" else "Expand Per-Scene Override",
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(chevronRotation)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val chipIds = (detectedSceneIds + attachedClips.map { it.sceneId } + selectedSceneId).distinct().sorted()
                            chipIds.forEach { sid ->
                                val isSelected = sid == selectedSceneId
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onSelectSceneId(sid) },
                                    label = {
                                        Text(
                                            text = "Scene $sid",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ForgeCyan.copy(alpha = 0.2f),
                                        selectedLabelColor = ForgeCyan
                                    ),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("scene_video_target_chip_$sid")
                                )
                            }
                        }
                        IconButton(
                            onClick = { onSelectSceneId((selectedSceneId - 1).coerceAtLeast(1)) },
                            enabled = selectedSceneId > 1,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = "Previous scene ID",
                                tint = TextSecondary
                            )
                        }
                        IconButton(
                            onClick = { onSelectSceneId(selectedSceneId + 1) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Next scene ID",
                                tint = ForgeCyan
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onAttachClipClick,
                        enabled = extractingSceneId == null,
                        border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.65f)),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("attach_scene_video_clip_button")
                    ) {
                        if (extractingSceneId != null) {
                            CircularProgressIndicator(
                                color = ForgeCyan,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Preparing Scene $extractingSceneId Media...",
                                style = MaterialTheme.typography.labelMedium,
                                color = ForgeCyan,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.FileUpload,
                                contentDescription = "Pin Video or Photo Override to Scene",
                                tint = ForgeCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Pin Override Media (Scene $selectedSceneId)",
                                style = MaterialTheme.typography.labelLarge,
                                color = ForgeCyan,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (attachedClips.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            attachedClips.sortedBy { it.sceneId }.forEach { clip ->
                                val isPhoto = clip.mediaType == SceneMediaType.IMAGE
                                val badgeColor = if (isPhoto) ForgeGold else ForgeCyan
                                Surface(
                                    color = StudioSurfaceElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, StudioOutlineSpecular.copy(alpha = 0.55f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isPhoto) Icons.Rounded.Image else Icons.Rounded.Videocam,
                                            contentDescription = if (isPhoto) "Photo attachment" else "Video attachment",
                                            tint = badgeColor,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Surface(
                                            color = badgeColor.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(0.6.dp, badgeColor.copy(alpha = 0.4f))
                                        ) {
                                            Text(
                                                text = if (isPhoto) "PHOTO" else "VIDEO",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = badgeColor,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Text(
                                            text = "Scene #${clip.sceneId} • ${clip.displayName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(
                                            onClick = { onRemoveClip(clip.sceneId) },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("remove_scene_video_${clip.sceneId}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Remove Scene ${clip.sceneId} media",
                                                tint = TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = onClearAll,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("clear_scene_videos_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Clear attached scene media",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Clear Media", color = TextSecondary, maxLines = 1, softWrap = false)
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
private fun MasterAudioBgmAccordionCard(
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    selectedBgmMode: BgmSourceMode,
    customBgmName: String,
    onSelectBgmMode: (BgmSourceMode) -> Unit,
    onImportBgm: () -> Unit,
    onClearBgm: () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "masterAudioChevron"
    )
    val badgeSummary = when (selectedBgmMode) {
        BgmSourceMode.NONE -> "BGM Off"
        BgmSourceMode.DARK_HORROR_DRONE -> "Horror Drone"
        BgmSourceMode.AMBIENT_LOFI_SYNTH -> "Lo-Fi Synth"
        BgmSourceMode.CUSTOM_AUDIO -> customBgmName.ifBlank { "Custom" }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, ObsidianSpecularBorderBrush),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpand() }
                    .minimumInteractiveComponentSize()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
                    .testTag("accordion_master_audio"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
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
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = "Master Audio & BGM",
                            tint = ForgeGold,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Master Audio & BGM",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "48kHz sidechain ducking (10% / 28%)",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = ForgeGold.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(0.8.dp, ForgeGold.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = badgeSummary,
                            style = MaterialTheme.typography.labelSmall,
                            color = ForgeGold,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .widthIn(max = 110.dp)
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse Master Audio" else "Expand Master Audio",
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(chevronRotation)
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BgmSourceMode.entries.forEach { mode ->
                        val isSelected = selectedBgmMode == mode
                        val accentColor = when (mode) {
                            BgmSourceMode.NONE -> TextSecondary
                            BgmSourceMode.DARK_HORROR_DRONE -> ForgeGold
                            BgmSourceMode.AMBIENT_LOFI_SYNTH -> ForgeCyan
                            BgmSourceMode.CUSTOM_AUDIO -> ForgeMint
                        }
                        val subtitleText = when (mode) {
                            BgmSourceMode.CUSTOM_AUDIO -> customBgmName.ifBlank {
                                "Uses your imported .mp3 / .wav track"
                            }
                            else -> mode.subtitle
                        }
                        Surface(
                            color = if (isSelected) accentColor.copy(alpha = 0.10f) else StudioSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) accentColor.copy(alpha = 0.75f) else StudioOutlineSpecular.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectBgmMode(mode) }
                                .minimumInteractiveComponentSize()
                                .testTag("bgm_option_${mode.storageKey}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onSelectBgmMode(mode) },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = accentColor,
                                        unselectedColor = TextSecondary
                                    )
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (mode == BgmSourceMode.CUSTOM_AUDIO && customBgmName.isNotBlank()) {
                                            ForgeMint
                                        } else {
                                            TextSecondary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (mode == BgmSourceMode.CUSTOM_AUDIO && customBgmName.isNotBlank()) {
                                    IconButton(
                                        onClick = onClearBgm,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("clear_custom_bgm_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Remove custom BGM",
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onImportBgm,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("import_bgm_button"),
                        border = BorderStroke(1.dp, ForgeGold.copy(alpha = 0.6f))
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FileUpload,
                            contentDescription = "Import custom BGM",
                            tint = ForgeGold,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (customBgmName.isNotBlank()) {
                                "Replace Custom BGM (.mp3 / .wav)"
                            } else {
                                "Import Custom BGM (.mp3 / .wav)"
                            },
                            color = ForgeGold,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BatchQueuePreviewCard(
    items: List<com.example.ui.viewmodel.QueuedRenderUiItem>,
    maxCount: Int,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceElevated),
        border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.45f)),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("batch_queue_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Batch Render Queue (${items.size}/$maxCount)",
                    style = MaterialTheme.typography.titleSmall,
                    color = ForgeCyan,
                    fontWeight = FontWeight.Bold
                )
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Clear All", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items.forEachIndexed { idx, item ->
                Surface(
                    color = StudioSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, StudioOutline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "#${idx + 1} • ${item.title}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = item.summary,
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeMint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { onRemove(item.id) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove queued item",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResumeCheckpointCard(
    checkpoint: com.example.model.RenderCheckpointSummary,
    onResume: () -> Unit,
    onDiscard: () -> Unit
) {
    val framesDone = (checkpoint.lastRenderedFrameIndex + 1).coerceAtLeast(0)
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceElevated),
        border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.7f)),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("resume_checkpoint_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Incomplete Render Saved",
                    style = MaterialTheme.typography.titleSmall,
                    color = ForgeAmber,
                    fontWeight = FontWeight.Bold
                )
                if (checkpoint.providerName.isNotBlank()) {
                    Text(
                        text = checkpoint.providerName,
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeCyan
                    )
                }
            }
            Text(
                text = "${checkpoint.title} • $framesDone / ${checkpoint.totalFrames} frames rendered (audio saved)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (checkpoint.pauseReason.isNotBlank()) {
                Text(
                    text = checkpoint.pauseReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onResume,
                    colors = ButtonDefaults.buttonColors(containerColor = ForgeAmber),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("resume_render_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Resume Render",
                        tint = Color.Black,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Resume", color = Color.Black, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onDiscard,
                    border = BorderStroke(1.dp, StudioOutline),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("discard_checkpoint_button")
                ) {
                    Text("Discard", color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun PipelineProgressCard(
    progress: com.example.model.GenerationProgress,
    canResumeFromCheckpoint: Boolean,
    onOpenVideos: () -> Unit,
    onOpenSettingsTab: () -> Unit,
    onResumeRender: () -> Unit,
    onCopyLog: () -> Unit
) {
    val steps = listOf(
        PipelineStep.SCRIPT,
        PipelineStep.AUDIO,
        PipelineStep.ART,
        PipelineStep.PUPPET_RENDER,
        PipelineStep.MUXING
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurfaceElevated),
        border = BorderStroke(
            1.dp,
            when (progress.step) {
                PipelineStep.COMPLETED -> ForgeMint
                PipelineStep.ERROR -> MaterialTheme.colorScheme.error
                else -> ForgeCoral
            }
        ),
        shape = MaterialTheme.shapes.large
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (progress.step) {
                        PipelineStep.COMPLETED -> "Export Complete!"
                        PipelineStep.ERROR -> "Pipeline Error"
                        else -> "Rendering in Background Service..."
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = when (progress.step) {
                        PipelineStep.COMPLETED -> ForgeMint
                        PipelineStep.ERROR -> MaterialTheme.colorScheme.error
                        else -> ForgeAmber
                    }
                )
                if (progress.providerInfo.isNotBlank()) {
                    Text(
                        text = progress.providerInfo,
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeCyan
                    )
                }
            }

            // 5-Step Pills
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                steps.forEach { st ->
                    val done = progress.step == PipelineStep.COMPLETED ||
                        (progress.step.index > st.index && progress.step.index > 0)
                    val active = progress.step == st
                    Surface(
                        modifier = Modifier.weight(1f),
                        color = when {
                            done -> ForgeMint.copy(alpha = 0.2f)
                            active -> ForgeCoral.copy(alpha = 0.25f)
                            else -> StudioSurfaceHighlight
                        },
                        shape = RoundedCornerShape(8.dp),
                        border = if (active) BorderStroke(1.dp, ForgeCoral) else null
                    ) {
                        Text(
                            text = st.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                done -> ForgeMint
                                active -> Color.White
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { progress.overallProgress.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (progress.step == PipelineStep.COMPLETED) ForgeMint else ForgeCoral,
                trackColor = StudioSurfaceHighlight
            )

            if (!progress.thermalPausedMessage.isNullOrBlank()) {
                Surface(
                    color = ForgeCoral.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ForgeCoral.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("thermal_cooling_banner")
                ) {
                    Text(
                        text = progress.thermalPausedMessage,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = ForgeAmber,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }

            progress.last3dScanResult?.let { scan ->
                PreRenderScanSummaryBox(scan = scan)
            }

            if (progress.warnings.isNotEmpty()) {
                Surface(
                    color = ForgeAmber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pipeline_warnings_box")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        progress.warnings.forEach { warning ->
                            Text(
                                text = "Notice: $warning",
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeAmber
                            )
                        }
                    }
                }
            }

            if (progress.step == PipelineStep.ERROR) {
                val rawErr = progress.errorMessage?.takeIf { it.isNotBlank() } ?: progress.statusMessage
                Surface(
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pipeline_error_box")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Error details",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "Exact Error Details",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        SelectionContainer {
                            Text(
                                text = rawErr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        if ((progress.canResume || canResumeFromCheckpoint) && !progress.isRunning) {
                            Button(
                                onClick = onResumeRender,
                                colors = ButtonDefaults.buttonColors(containerColor = ForgeAmber),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("error_resume_render_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Resume from checkpoint",
                                    tint = Color.Black,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Resume Saved Render",
                                    color = Color.Black,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onOpenSettingsTab,
                            border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("error_open_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = "Go to API & Settings",
                                tint = ForgeAmber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Go to API & Settings",
                                color = ForgeAmber,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = progress.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (progress.step == PipelineStep.COMPLETED) {
                Button(
                    onClick = onOpenVideos,
                    colors = ButtonDefaults.buttonColors(containerColor = ForgeMint),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Open Gallery",
                        tint = Color.Black
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Watch in Videos Gallery", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onCopyLog,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("copy_log_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy diagnostic log",
                        tint = ForgeCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Copy log",
                        color = ForgeCyan,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun studioTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ForgeGold,
    unfocusedBorderColor = StudioOutlineSpecular,
    focusedContainerColor = StudioSurfaceElevated,
    unfocusedContainerColor = StudioObsidian.copy(alpha = 0.85f)
)
