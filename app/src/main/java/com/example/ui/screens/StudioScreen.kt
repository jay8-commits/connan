package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MovieCreation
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BuiltInPrompts
import com.example.llm.DirectStoryboardParser
import com.example.model.PipelineStep
import com.example.model.SceneVideoAttachment
import com.example.model.TtsProviderType
import com.example.model.VideoAspectRatio
import com.example.render.Safe3dSupport
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCoralDark
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceHighlight
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.MainViewModel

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

    val sceneVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.attachSceneVideoClip(targetSceneVideoId, uri)
            }
        }
    )

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ ->
            // Start generation whether granted or denied (service still runs foreground)
            viewModel.startGeneration(voiceIdDraft = voiceInput, voiceIdCatDraft = voiceCatInput)
        }
    )

    fun triggerGenerate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.startGeneration(voiceIdDraft = voiceInput, voiceIdCatDraft = voiceCatInput)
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
            // Studio Header Banner
            StudioTopHeader(aspectRatio = aspectRatio)

            // Direct Storyboard / Script Input Card (Local Direct Script Workflow)
            DirectScriptInputCard(
                scriptText = directScriptText,
                onScriptChange = { viewModel.updateDirectScriptText(it) },
                onImportFile = {
                    directScriptLauncher.launch(
                        arrayOf("text/html", "image/svg+xml", "application/json", "text/plain", "*/*")
                    )
                },
                onCopyTemplate = {
                    clipboardManager.setText(AnnotatedString(DirectStoryboardParser.COPY_JSON_TEMPLATE))
                    viewModel.notifyMessage("Copied JSON storyboard template to clipboard")
                },
                onOpenPreview = onOpenPreviewTab,
                onClear = { viewModel.updateDirectScriptText("") }
            )

            // Per-scene CCTV / Documentary MP4 Video Clip Attachment Card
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
            SceneVideoAttachmentsCard(
                detectedSceneIds = detectedSceneIds,
                selectedSceneId = targetSceneVideoId,
                onSelectSceneId = { targetSceneVideoId = it.coerceIn(1, 99) },
                attachedClips = settings.sceneVideoClips,
                extractingSceneId = extractingSceneVideoId,
                onAttachClipClick = {
                    sceneVideoLauncher.launch(arrayOf("video/mp4", "video/*"))
                },
                onRemoveClip = { viewModel.removeSceneVideoClip(it) },
                onClearAll = { viewModel.clearSceneVideoClips() }
            )

            if (static3dReport.isWebGl) {
                Static3dHtmlCheckCard(
                    staticReport = static3dReport,
                    activeTier = resolved3dTier,
                    lastScanResult = progress.last3dScanResult,
                    onOpen3dDoctor = { show3dDoctorDialog = true }
                )
            }

            // Format & Dual Voices Selector
            Card(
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
                                    .background(ForgeCoral.copy(alpha = 0.14f))
                                    .border(1.dp, ForgeCoral.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = ForgeCoral,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "Video Format & Dual Voices",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Canvas aspect ratio & ${settings.ttsProvider.displayName} routing",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                        Surface(
                            onClick = onOpenSettingsTab,
                            color = ForgeCyan.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.45f)),
                            modifier = Modifier.testTag("studio_active_provider_badge")
                        ) {
                            Text(
                                text = settings.ttsProvider.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeCyan,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    // Aspect Ratio Switcher (9:16 Vertical vs 16:9 Widescreen)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Video Aspect Ratio",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            VideoAspectRatio.entries.forEach { ratioOption ->
                                val selected = aspectRatio == ratioOption
                                val accent = if (ratioOption == VideoAspectRatio.PORTRAIT_9_16) ForgeCoral else ForgeCyan
                                val tag = if (ratioOption == VideoAspectRatio.PORTRAIT_9_16) "aspect_ratio_9_16" else "aspect_ratio_16_9"
                                Surface(
                                    onClick = { viewModel.selectAspectRatio(ratioOption) },
                                    color = if (selected) accent.copy(alpha = 0.14f) else StudioSurfaceElevated,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) accent.copy(alpha = 0.85f) else StudioOutline
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 52.dp)
                                        .testTag(tag)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = ratioOption.shortLabel,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) accent else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (ratioOption == VideoAspectRatio.PORTRAIT_9_16) {
                                                "1080x1920 • Shorts"
                                            } else {
                                                "1920x1080 • YouTube"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) accent.copy(alpha = 0.9f) else TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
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
                        // ElevenLabs Voice Presets + Editable Dual Voice IDs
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
                                        selectedContainerColor = ForgeCoral.copy(alpha = 0.18f),
                                        selectedLabelColor = ForgeCoral
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = active,
                                        borderColor = StudioOutline,
                                        selectedBorderColor = ForgeCoral.copy(alpha = 0.7f)
                                    ),
                                    label = {
                                        Text(
                                            text = "${preset.name} • ${preset.tag}",
                                            style = MaterialTheme.typography.labelSmall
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
                            border = BorderStroke(1.dp, StudioOutline),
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
                                    modifier = Modifier.weight(1f),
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
                                    Text("Configure", color = ForgeAmber, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            CustomBgmCard(
                selectedBgmMode = settings.bgmSourceMode,
                customBgmName = settings.customBgmName,
                onSelectBgmMode = { viewModel.setBgmSourceMode(it) },
                onImportBgm = { uri -> viewModel.importCustomBgm(uri) },
                onClearBgm = { viewModel.clearCustomBgm() }
            )

            // 5. GENERATE VIDEO CTA + ADD TO BATCH QUEUE (UP TO 5) + LIVE PIPELINE STEPPER
            val activePlusQueued = if (progress.isRunning) {
                1 + progress.queuedBatchCount
            } else {
                stagedRenderQueue.size
            }
            val maxQueue = com.example.service.VideoGenerationService.MAX_BATCH_QUEUE_SIZE

            if (availableCheckpoint != null && !progress.isRunning) {
                ResumeCheckpointCard(
                    checkpoint = availableCheckpoint!!,
                    onResume = { viewModel.resumeRender() },
                    onDiscard = { viewModel.discardCheckpoint() }
                )
            }

            if (!progress.isRunning) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(54.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(ForgeCoral, ForgeCoralDark)
                                )
                            )
                            .border(
                                width = 1.dp,
                                color = Color.White.copy(alpha = 0.22f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { triggerGenerate() }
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
                                tint = Color.White,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (stagedRenderQueue.isNotEmpty()) {
                                    "Render Batch (${stagedRenderQueue.size})"
                                } else {
                                    "Generate Video"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { viewModel.addToRenderQueue(voiceIdDraft = voiceInput, voiceIdCatDraft = voiceCatInput) },
                        enabled = stagedRenderQueue.size < maxQueue,
                        border = BorderStroke(1.2.dp, ForgeCyan.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("add_to_queue_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add to Queue",
                            tint = ForgeCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (stagedRenderQueue.isEmpty()) "Add to Queue" else "Queue (${stagedRenderQueue.size}/$maxQueue)",
                            style = MaterialTheme.typography.labelLarge,
                            color = ForgeCyan,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { viewModel.cancelGeneration() },
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("cancel_render_button"),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Cancel",
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (progress.totalBatchCount > 1) {
                                "Cancel Batch (${progress.currentBatchIndex}/${progress.totalBatchCount})"
                            } else {
                                "Cancel Render"
                            },
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = { viewModel.addToRenderQueue(voiceIdDraft = voiceInput, voiceIdCatDraft = voiceCatInput) },
                        enabled = activePlusQueued < maxQueue,
                        border = BorderStroke(1.5.dp, ForgeCyan.copy(alpha = 0.8f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(50.dp)
                            .testTag("add_to_queue_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QueuePlayNext,
                            contentDescription = "Add to Queue",
                            tint = ForgeCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Queue ($activePlusQueued/$maxQueue)",
                            style = MaterialTheme.typography.labelLarge,
                            color = ForgeCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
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

            Spacer(modifier = Modifier.height(16.dp))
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
private fun StudioTopHeader(aspectRatio: VideoAspectRatio) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF15192B), Color(0xFF0E1320), Color(0xFF1B141D))
                )
            )
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(ForgeCoral.copy(alpha = 0.22f), Color.Transparent),
                        center = Offset(size.width * 0.14f, size.height * 0.22f),
                        radius = size.width * 0.45f
                    ),
                    center = Offset(size.width * 0.14f, size.height * 0.22f),
                    radius = size.width * 0.45f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(ForgeCyan.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width * 0.92f, size.height * 0.85f),
                        radius = size.width * 0.4f
                    ),
                    center = Offset(size.width * 0.92f, size.height * 0.85f),
                    radius = size.width * 0.4f
                )
            }
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        StudioOutlineSpecular.copy(alpha = 0.8f),
                        StudioOutline.copy(alpha = 0.7f)
                    )
                ),
                shape = RoundedCornerShape(22.dp)
            )
            .padding(horizontal = 16.dp, vertical = 15.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(ForgeCoral, ForgeAmber)
                            )
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "TWIS Studio Emblem",
                        tint = StudioObsidian,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "TWIS",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 23.sp,
                                letterSpacing = 1.2.sp
                            ),
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Surface(
                            color = Color.White.copy(alpha = 0.06f),
                            shape = CircleShape,
                            border = BorderStroke(0.75.dp, StudioOutlineSpecular.copy(alpha = 0.55f))
                        ) {
                            Text(
                                text = "made by jay solis",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp),
                                color = TextMuted,
                                modifier = Modifier
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .testTag("creator_credit_badge")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${aspectRatio.width}x${aspectRatio.height} • 30fps Direct Video Engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                color = ForgeCoral.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, ForgeCoral.copy(alpha = 0.45f))
            ) {
                Text(
                    text = aspectRatio.shortLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = ForgeAmber,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun DirectScriptInputCard(
    scriptText: String,
    onScriptChange: (String) -> Unit,
    onImportFile: () -> Unit,
    onCopyTemplate: () -> Unit,
    onOpenPreview: () -> Unit,
    onClear: () -> Unit
) {
    val summary = remember(scriptText) {
        if (scriptText.isBlank()) "Ready" else DirectStoryboardParser.estimatePreviewSummary(scriptText)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeMint.copy(alpha = 0.55f), StudioOutline.copy(alpha = 0.8f))
            )
        ),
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
                    modifier = Modifier.weight(1f)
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
                            imageVector = Icons.Rounded.Code,
                            contentDescription = "Direct Storyboard / Script Input",
                            tint = ForgeMint,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Text(
                        text = "Direct Storyboard / Script",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = ForgeMint.copy(alpha = 0.14f),
                    shape = CircleShape,
                    border = BorderStroke(0.8.dp, ForgeMint.copy(alpha = 0.35f))
                ) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeMint,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            Text(
                text = "Paste scene JSON, HTML5/SVG animation code, or plain script in any language — renders with your selected TTS voice & MP4 export.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onImportFile,
                    border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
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
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Import HTML / JSON / TXT",
                        style = MaterialTheme.typography.labelMedium,
                        color = ForgeCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onCopyTemplate,
                    border = BorderStroke(1.dp, ForgeMint.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("copy_json_template_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "Copy JSON Template",
                        tint = ForgeMint,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Copy JSON Template",
                        style = MaterialTheme.typography.labelMedium,
                        color = ForgeMint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedTextField(
                value = scriptText,
                onValueChange = onScriptChange,
                label = { Text("JSON, Raw HTML/SVG, or Plain Script (Any Language)") },
                placeholder = {
                    Text("Paste {\"scenes\": [...]} JSON, <!DOCTYPE html>/<svg> bespoke animation code, OR plain script in English, Tagalog, or any language...")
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
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onOpenPreview,
                    enabled = scriptText.isNotBlank(),
                    border = BorderStroke(
                        1.dp,
                        if (scriptText.isNotBlank()) ForgeAmber.copy(alpha = 0.7f) else StudioOutline
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("open_preview_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Slideshow,
                        contentDescription = "Preview storyboard",
                        tint = if (scriptText.isNotBlank()) ForgeAmber else TextSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Preview (360×640)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (scriptText.isNotBlank()) ForgeAmber else TextSecondary
                    )
                }

                if (scriptText.isNotEmpty()) {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("clear_direct_script_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Clear direct script",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Clear Script",
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneVideoAttachmentsCard(
    detectedSceneIds: List<Int>,
    selectedSceneId: Int,
    onSelectSceneId: (Int) -> Unit,
    attachedClips: List<SceneVideoAttachment>,
    extractingSceneId: Int?,
    onAttachClipClick: () -> Unit,
    onRemoveClip: (Int) -> Unit,
    onClearAll: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeCyan.copy(alpha = 0.5f), StudioOutline.copy(alpha = 0.8f))
            )
        ),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scene_video_attachments_card")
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
                            imageVector = Icons.Rounded.Videocam,
                            contentDescription = "Scene Video Clips",
                            tint = ForgeCyan,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Scene Video Clips (CCTV / B-Roll)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Extracts 12fps frames (640×360 JPEG) to tf_vid/ for smooth WebView playback",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
                if (attachedClips.isNotEmpty()) {
                    Surface(
                        color = ForgeCyan.copy(alpha = 0.14f),
                        shape = CircleShape,
                        border = BorderStroke(0.8.dp, ForgeCyan.copy(alpha = 0.35f))
                    ) {
                        Text(
                            text = "${attachedClips.size} attached",
                            style = MaterialTheme.typography.labelSmall,
                            color = ForgeCyan,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // Scene ID picker + stepper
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
                    val chipIds = (detectedSceneIds + selectedSceneId).distinct().sorted()
                    chipIds.forEach { sid ->
                        val isSelected = sid == selectedSceneId
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectSceneId(sid) },
                            label = {
                                Text(
                                    text = "Scene $sid",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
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
                    onClick = { onSelectSceneId((selectedSceneId + 1).coerceAtMost(99)) },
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
                        text = "Extracting Scene $extractingSceneId frames (12fps)...",
                        style = MaterialTheme.typography.labelMedium,
                        color = ForgeCyan,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = "Attach Scene Video Clip",
                        tint = ForgeCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Attach Scene Video Clip (Scene $selectedSceneId)",
                        style = MaterialTheme.typography.labelLarge,
                        color = ForgeCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (attachedClips.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    attachedClips.sortedBy { it.sceneId }.forEach { clip ->
                        Surface(
                            color = StudioSurfaceElevated,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, StudioOutline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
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
                                        contentDescription = "Remove Scene ${clip.sceneId} video clip",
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
                                contentDescription = "Clear attached scene videos",
                                tint = TextSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Clear Clips", color = TextSecondary)
                        }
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
    focusedBorderColor = ForgeCoral,
    unfocusedBorderColor = StudioOutline,
    focusedContainerColor = StudioSurfaceElevated,
    unfocusedContainerColor = StudioObsidian.copy(alpha = 0.55f)
)
