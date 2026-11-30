package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.Doctor3dReport
import com.example.model.Doctor3dStatus
import com.example.model.PreRender3dScanResult
import com.example.model.Safe3dMode
import com.example.model.Safe3dTier
import com.example.render.Html3dStaticCheckReport
import com.example.render.Safe3dSupport
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCrimson
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun Safe3dSettingsCard(
    selectedMode: Safe3dMode,
    doctorReport: Doctor3dReport?,
    rememberedTier: Safe3dTier?,
    isRunningDoctor: Boolean,
    liveDoctorStatus: String?,
    onSelectMode: (Safe3dMode) -> Unit,
    onRunDoctor: () -> Unit,
    onOpenDoctorDialog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val resolvedTier = Safe3dSupport.resolveEffective3dTier(
        mode = selectedMode,
        doctorReport = doctorReport,
        rememberedDeviceTier = rememberedTier
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(ForgeCyan.copy(alpha = 0.55f), StudioOutline.copy(alpha = 0.75f))
            )
        ),
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .fillMaxWidth()
            .testTag("safe_3d_settings_card")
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
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ForgeCyan.copy(alpha = 0.14f))
                            .border(1.dp, ForgeCyan.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ViewInAr,
                            contentDescription = "Safe 3D Rendering",
                            tint = ForgeCyan,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Safe 3D Mode & 3D Doctor",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "WebGL diagnostics, GPU fallback tiers & hardware probe",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                    }
                }
                DoctorStatusBadge(status = doctorReport?.status ?: Doctor3dStatus.UNTESTED)
            }

            // 3D Mode selector (Auto / Tier 0 / Tier 1 / Tier 2)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "3D Mode",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = ForgeAmber,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "Active: ${resolvedTier.shortLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeMint,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Safe3dMode.entries.forEach { mode ->
                        val selected = mode == selectedMode
                        Surface(
                            onClick = { onSelectMode(mode) },
                            color = if (selected) ForgeCyan.copy(alpha = 0.16f) else StudioSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) ForgeCyan.copy(alpha = 0.85f) else StudioOutline
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp)
                                .testTag("safe_3d_mode_${mode.storageKey}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = mode.shortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) ForgeCyan else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1
                                )
                                Text(
                                    text = when (mode) {
                                        Safe3dMode.AUTO -> "Doctor"
                                        Safe3dMode.TIER_0 -> "Std"
                                        Safe3dMode.TIER_1 -> "SafeGL"
                                        Safe3dMode.TIER_2 -> "Canvas"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) ForgeCyan.copy(alpha = 0.9f) else TextSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                Text(
                    text = selectedMode.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }

            if (resolvedTier == Safe3dTier.TIER_2_COMPAT_CAPTURE) {
                Surface(
                    color = ForgeAmber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = "Tier 2 warning",
                            tint = ForgeAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Tier 2 captures only the WebGL canvas (toDataURL). HTML DOM overlays (HUD/fade) are not included.",
                            style = MaterialTheme.typography.labelSmall,
                            color = ForgeAmber
                        )
                    }
                }
            }

            // 3D Doctor Report Summary
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isRunningDoctor && !liveDoctorStatus.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = ForgeCyan
                            )
                            Text(
                                text = liveDoctorStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else if (doctorReport == null || doctorReport.status == Doctor3dStatus.UNTESTED) {
                        Text(
                            text = "3D Doctor has not tested this phone yet. It also runs automatically before your first 3D HTML render.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    } else {
                        Text(
                            text = doctorReport.summaryMessage.ifBlank {
                                "${doctorReport.status.displayLabel} • ${doctorReport.recommendedTier.displayName}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (doctorReport.rendererString.isNotBlank()) {
                            Text(
                                text = "GPU: ${doctorReport.rendererString}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (rememberedTier != null) {
                            Text(
                                text = "Remembered fallback tier for this device: ${rememberedTier.displayName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ForgeAmber
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val hasTested = doctorReport != null && doctorReport.status != Doctor3dStatus.UNTESTED
                Button(
                    onClick = onRunDoctor,
                    enabled = !isRunningDoctor,
                    colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("test_3d_doctor_button")
                ) {
                    if (isRunningDoctor) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.Black
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Testing 3D...", color = Color.Black, fontWeight = FontWeight.Bold)
                    } else {
                        Icon(
                            imageVector = if (hasTested) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                            contentDescription = "Test my phone's 3D",
                            tint = Color.Black,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (hasTested) "Run again" else "Test my phone's 3D",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                OutlinedButton(
                    onClick = onOpenDoctorDialog,
                    border = BorderStroke(1.dp, StudioOutlineSpecular),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("open_3d_doctor_dialog_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Build,
                        contentDescription = "3D Doctor Details",
                        tint = ForgeAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Details",
                        color = ForgeAmber,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun Static3dHtmlCheckCard(
    staticReport: Html3dStaticCheckReport,
    activeTier: Safe3dTier,
    lastScanResult: PreRender3dScanResult?,
    onOpen3dDoctor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = when {
        staticReport.hasErrors -> ForgeCrimson.copy(alpha = 0.7f)
        staticReport.hasWarnings -> ForgeAmber.copy(alpha = 0.65f)
        else -> ForgeMint.copy(alpha = 0.55f)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, borderColor),
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .fillMaxWidth()
            .testTag("static_3d_check_card")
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ViewInAr,
                        contentDescription = "3D WebGL Detected",
                        tint = ForgeCyan,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "3D WebGL Scene Check (Read-Only)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Active 3D Tier: ${activeTier.displayName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ForgeCyan
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpen3dDoctor,
                    border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("studio_open_3d_doctor_button")
                ) {
                    Text("3D Doctor", style = MaterialTheme.typography.labelMedium, color = ForgeCyan)
                }
            }

            if (!staticReport.hasErrors && !staticReport.hasWarnings) {
                Surface(
                    color = ForgeMint.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(0.8.dp, ForgeMint.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Compatible",
                            tint = ForgeMint,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Static check passed: compatible with offline Three.js r128 core.",
                            style = MaterialTheme.typography.labelSmall,
                            color = ForgeMint
                        )
                    }
                }
            }

            if (staticReport.hasErrors) {
                Surface(
                    color = ForgeCrimson.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ForgeCrimson.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Compatibility Errors (${staticReport.errors.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = ForgeCrimson
                        )
                        staticReport.errors.forEach { issue ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = ForgeCrimson,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = issue.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            if (staticReport.hasWarnings) {
                Surface(
                    color = ForgeAmber.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ForgeAmber.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Performance Warnings (${staticReport.warnings.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = ForgeAmber
                        )
                        staticReport.warnings.forEach { issue ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = ForgeAmber,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = issue.message,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForgeAmber
                                )
                            }
                        }
                    }
                }
            }

            if (staticReport.glbModels.isNotEmpty()) {
                Surface(
                    color = StudioSurfaceElevated,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("static_3d_glb_models_box")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Referenced GLB Models (${staticReport.glbModels.size})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = ForgeCyan
                        )
                        staticReport.glbModels.forEach { glb ->
                            val meta = glb.metadata
                            val summaryText = when {
                                !glb.isValidFilename -> "${glb.filename}: invalid filename"
                                !glb.isImported && glb.isRemoteAutoDownload ->
                                    "${glb.filename}: remote .glb (auto-downloads & caches on load)"
                                !glb.isImported -> "${glb.filename}: missing (import in Models tab)"
                                meta != null && meta.isValidGlb ->
                                    "${glb.filename} (${com.example.render.GlbBinaryParser.formatBytes(meta.fileSizeBytes)}, ${meta.magicString} v${meta.version}): ${meta.meshCount} meshes, ${meta.materialCount} mats, ${meta.textureCount} tex, ${meta.animationCount} anims, ~${meta.estimatedTriangles} tris"
                                else -> "${glb.filename}: invalid GLB (${meta?.errorMessage ?: "error"})"
                            }
                            val textColor = when {
                                glb.isRemoteAutoDownload && !glb.isImported -> MaterialTheme.colorScheme.onSurface
                                glb.isImported && meta?.isValidGlb == true && meta.unsupportedExtensionsRequired.isEmpty() ->
                                    MaterialTheme.colorScheme.onSurface
                                else -> ForgeCrimson
                            }
                            Text(
                                text = summaryText,
                                style = MaterialTheme.typography.labelSmall,
                                color = textColor
                            )
                        }
                    }
                }
            }

            lastScanResult?.let { scan ->
                PreRenderScanSummaryBox(scan = scan)
            }
        }
    }
}

@Composable
fun PreRenderScanSummaryBox(
    scan: PreRender3dScanResult,
    modifier: Modifier = Modifier
) {
    val estMin = scan.estimatedTotalCaptureSec / 60.0
    Surface(
        color = StudioSurfaceElevated,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ForgeCyan.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("pre_render_3d_scan_box")
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Pre-Render 3D Scan (${scan.sampleCount} probe points)",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = ForgeCyan
            )
            Text(
                text = "Max Tris: ${scan.maxTriangles} • Max Draws: ${scan.maxDrawCalls} • Avg: ${String.format(Locale.US, "%.0f", scan.avgFrameMs)} ms/f • Est: ${String.format(Locale.US, "%.1f", estMin)} min",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (scan.rendererString.isNotBlank()) {
                Text(
                    text = "GPU: ${scan.rendererString}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun Doctor3dDialog(
    report: Doctor3dReport?,
    rememberedTier: Safe3dTier?,
    isRunning: Boolean,
    liveStatus: String?,
    onRunDoctor: (Safe3dTier?) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        modifier = Modifier.testTag("doctor_3d_dialog"),
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ViewInAr,
                    contentDescription = null,
                    tint = ForgeCyan
                )
                Text("3D Doctor", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Renders the built-in 270x480 Three.js test cube through WebViewFrameRenderer to verify WebGL GPU acceleration, frame pixels, and context stability.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                if (isRunning) {
                    Surface(
                        color = ForgeCyan.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = ForgeCyan
                            )
                            Text(
                                text = liveStatus ?: "Testing WebGL...",
                                style = MaterialTheme.typography.bodySmall,
                                color = ForgeCyan
                            )
                        }
                    }
                }

                if (report != null && report.status != Doctor3dStatus.UNTESTED) {
                    Surface(
                        color = StudioSurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Result: ${report.status.displayLabel}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                DoctorStatusBadge(status = report.status)
                            }
                            HorizontalDivider(color = StudioOutline.copy(alpha = 0.6f))
                            DoctorMetricRow("Recommended Tier", report.recommendedTier.displayName)
                            DoctorMetricRow("Tier Tested", report.tierTested.displayName)
                            DoctorMetricRow(
                                "GPU Renderer",
                                report.rendererString.ifBlank { "Unknown" }
                            )
                            DoctorMetricRow(
                                "WebGL Version",
                                report.webGlVersion.ifBlank { "Unknown" }
                            )
                            DoctorMetricRow(
                                "Max Texture Size",
                                if (report.maxTextureSize > 0) "${report.maxTextureSize} px" else "Unknown"
                            )
                            DoctorMetricRow(
                                "Avg Capture Speed",
                                "${String.format(Locale.US, "%.0f", report.avgFrameMs)} ms / frame"
                            )
                            DoctorMetricRow(
                                "Frames Visible / Animating",
                                "${report.hasNonBlankFrames} / ${report.framesDiffer}"
                            )
                            DoctorMetricRow(
                                "Software Renderer",
                                if (report.isSoftwareRenderer) "Yes (Slow)" else "No (Hardware)"
                            )
                            if (rememberedTier != null) {
                                DoctorMetricRow("Remembered Safe Tier", rememberedTier.displayName)
                            }
                        }
                    }
                }

                Text(
                    text = "Run test:",
                    style = MaterialTheme.typography.labelMedium,
                    color = ForgeAmber,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Safe3dTier.entries.forEach { tier ->
                        OutlinedButton(
                            onClick = { onRunDoctor(tier) },
                            enabled = !isRunning,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("doctor_probe_${tier.storageKey}")
                        ) {
                            Text(tier.shortLabel, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onRunDoctor(null) },
                enabled = !isRunning,
                colors = ButtonDefaults.buttonColors(containerColor = ForgeCyan),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dialog_run_doctor_auto_button")
            ) {
                Text(
                    text = if (report != null && report.status != Doctor3dStatus.UNTESTED) {
                        "Run Auto Again"
                    } else {
                        "Test my phone's 3D"
                    },
                    color = Color.Black,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun DoctorMetricRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            modifier = Modifier.weight(0.45f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(0.55f)
        )
    }
}

@Composable
private fun DoctorStatusBadge(status: Doctor3dStatus) {
    val color = when (status) {
        Doctor3dStatus.OK -> ForgeMint
        Doctor3dStatus.NEEDS_SAFE_MODE -> ForgeAmber
        Doctor3dStatus.NOT_SUPPORTED -> ForgeCrimson
        Doctor3dStatus.UNTESTED -> TextSecondary
    }
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = CircleShape,
        border = BorderStroke(0.9.dp, color.copy(alpha = 0.55f))
    ) {
        Text(
            text = status.displayLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}
