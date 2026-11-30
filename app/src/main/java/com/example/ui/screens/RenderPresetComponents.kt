package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.CaptionPillStyle
import com.example.model.CaptionStylePreset
import com.example.model.VideoQualityPreset
import com.example.ui.theme.ForgeAmber
import com.example.ui.theme.ForgeCoral
import com.example.ui.theme.ForgeCyan
import com.example.ui.theme.ForgeMint
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextSecondary

@Composable
fun BurnCaptionsAndSrtToggleSection(
    burnCaptionsEnabled: Boolean,
    exportSrtEnabled: Boolean,
    onToggleBurnCaptions: (Boolean) -> Unit,
    onToggleExportSrt: (Boolean) -> Unit,
    burnTestTag: String,
    srtTestTag: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            color = StudioSurfaceElevated,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (burnCaptionsEnabled) ForgeCyan.copy(alpha = 0.5f) else StudioOutline
            ),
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
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Burned-In Captions",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Render word-by-word captions onto the video frames (turn off for clean documentary/LEMMiNO visuals)",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = burnCaptionsEnabled,
                    onCheckedChange = onToggleBurnCaptions,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioObsidian,
                        checkedTrackColor = ForgeCyan,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = StudioSurface
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(burnTestTag)
                )
            }
        }

        Surface(
            color = StudioSurfaceElevated,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (exportSrtEnabled) ForgeMint.copy(alpha = 0.45f) else StudioOutline
            ),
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
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Export .SRT Sidecar",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Save a timed .srt subtitle file alongside the exported video (in Downloads/ToonForgeTagalog)",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
                Switch(
                    checked = exportSrtEnabled,
                    onCheckedChange = onToggleExportSrt,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = StudioObsidian,
                        checkedTrackColor = ForgeMint,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = StudioSurface
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag(srtTestTag)
                )
            }
        }
    }
}

@Composable
fun CompactQualityAndCaptionControls(
    selectedQuality: VideoQualityPreset,
    selectedCaptionStyle: CaptionStylePreset,
    burnCaptionsEnabled: Boolean = false,
    exportSrtEnabled: Boolean = true,
    onSelectQuality: (VideoQualityPreset) -> Unit,
    onSelectCaptionStyle: (CaptionStylePreset) -> Unit,
    onToggleBurnCaptions: (Boolean) -> Unit = {},
    onToggleExportSrt: (Boolean) -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BurnCaptionsAndSrtToggleSection(
            burnCaptionsEnabled = burnCaptionsEnabled,
            exportSrtEnabled = exportSrtEnabled,
            onToggleBurnCaptions = onToggleBurnCaptions,
            onToggleExportSrt = onToggleExportSrt,
            burnTestTag = "studio_burn_captions_switch",
            srtTestTag = "studio_export_srt_switch"
        )

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Export Quality",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VideoQualityPreset.entries.forEach { preset ->
                    val selected = preset == selectedQuality
                    Surface(
                        onClick = { onSelectQuality(preset) },
                        color = if (selected) ForgeMint.copy(alpha = 0.14f) else StudioSurfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) ForgeMint.copy(alpha = 0.85f) else StudioOutline
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("studio_quality_${preset.storageKey}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = preset.displayName.substringBefore(" ("),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) ForgeMint else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                            Text(
                                text = "${preset.bitrateBps / 1_000_000} Mbps",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) ForgeMint.copy(alpha = 0.9f) else TextSecondary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }

        if (burnCaptionsEnabled) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Caption Style Preset",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                    Text(
                        text = selectedCaptionStyle.description,
                        style = MaterialTheme.typography.labelSmall,
                        color = ForgeCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CaptionStylePreset.entries.forEach { preset ->
                        val selected = preset == selectedCaptionStyle
                        val highlightCol = Color(preset.highlightColorArgb)
                        Surface(
                            onClick = { onSelectCaptionStyle(preset) },
                            color = if (selected) highlightCol.copy(alpha = 0.15f) else StudioSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) highlightCol.copy(alpha = 0.85f) else StudioOutline
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("studio_caption_${preset.storageKey}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(highlightCol)
                                        .border(1.dp, Color(preset.textColorArgb), CircleShape)
                                )
                                Text(
                                    text = preset.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun VideoQualityAndCaptionSettingsCard(
    selectedQuality: VideoQualityPreset,
    selectedCaptionStyle: CaptionStylePreset,
    burnCaptionsEnabled: Boolean = false,
    exportSrtEnabled: Boolean = true,
    onSelectQuality: (VideoQualityPreset) -> Unit,
    onSelectCaptionStyle: (CaptionStylePreset) -> Unit,
    onToggleBurnCaptions: (Boolean) -> Unit = {},
    onToggleExportSrt: (Boolean) -> Unit = {}
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.verticalGradient(
                colors = listOf(StudioOutlineSpecular.copy(alpha = 0.65f), StudioOutline.copy(alpha = 0.7f))
            )
        ),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.testTag("quality_caption_settings_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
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
                        imageVector = Icons.Rounded.HighQuality,
                        contentDescription = null,
                        tint = ForgeCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column {
                    Text(
                        text = "Video Quality & Captions",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "MP4 bitrate & karaoke subtitle styling (vertical position kept constant)",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Export Bitrate Quality",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = ForgeAmber
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    VideoQualityPreset.entries.forEach { preset ->
                        val selected = preset == selectedQuality
                        Surface(
                            onClick = { onSelectQuality(preset) },
                            color = if (selected) ForgeCyan.copy(alpha = 0.16f) else StudioSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) ForgeCyan else StudioOutline
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 56.dp)
                                .testTag("settings_quality_${preset.storageKey}")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = preset.displayName.substringBefore(" ("),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (selected) ForgeCyan else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${preset.bitrateBps / 1_000_000} Mbps",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                }
                Text(
                    text = selectedQuality.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }

            BurnCaptionsAndSrtToggleSection(
                burnCaptionsEnabled = burnCaptionsEnabled,
                exportSrtEnabled = exportSrtEnabled,
                onToggleBurnCaptions = onToggleBurnCaptions,
                onToggleExportSrt = onToggleExportSrt,
                burnTestTag = "settings_burn_captions_switch",
                srtTestTag = "settings_export_srt_switch"
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Subtitles,
                        contentDescription = null,
                        tint = ForgeCoral,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (burnCaptionsEnabled) "Caption Style Presets" else "Caption Style Presets (Burned Captions Off)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = ForgeCoral
                    )
                }

                // Miniature live caption sample banner
                CaptionStylePreviewSample(preset = selectedCaptionStyle)

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    CaptionStylePreset.entries.forEach { preset ->
                        val selected = preset == selectedCaptionStyle
                        val accent = Color(preset.highlightColorArgb)
                        Surface(
                            onClick = { onSelectCaptionStyle(preset) },
                            color = if (selected) accent.copy(alpha = 0.13f) else StudioSurfaceElevated,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) accent else StudioOutline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("settings_caption_${preset.storageKey}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                            .border(2.dp, Color(preset.textColorArgb), CircleShape)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = preset.displayName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = preset.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                }
                                if (selected) {
                                    Text(
                                        text = "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = accent,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(start = 8.dp)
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
private fun CaptionStylePreviewSample(preset: CaptionStylePreset) {
    val pillShape = RoundedCornerShape(
        when (preset.pillStyle) {
            CaptionPillStyle.SOLID_DARK -> 14.dp
            CaptionPillStyle.ACCENT_BORDER -> 12.dp
            else -> 10.dp
        }
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(Color(0xFF1A2238), Color(0xFF101624), Color(0xFF23182A))
                )
            )
            .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
            .padding(vertical = 16.dp, horizontal = 12.dp)
            .testTag("caption_style_sample_box"),
        contentAlignment = Alignment.Center
    ) {
        val pillModifier = if (preset.pillStyle == CaptionPillStyle.NONE) {
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        } else {
            Modifier
                .clip(pillShape)
                .background(Color(preset.pillFillArgb))
                .border(
                    width = if (preset.pillStyle == CaptionPillStyle.ACCENT_BORDER) 1.5.dp else 1.dp,
                    color = Color(preset.pillBorderArgb),
                    shape = pillShape
                )
                .padding(horizontal = 14.dp, vertical = 8.dp)
        }

        Box(modifier = pillModifier) {
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color(preset.textColorArgb))) {
                        append("BAKIT ")
                    }
                    withStyle(SpanStyle(color = Color(preset.highlightColorArgb))) {
                        append("SIKRETO")
                    }
                },
                style = TextStyle(
                    fontSize = (18f * preset.fontSizeScale).sp,
                    fontWeight = FontWeight.ExtraBold,
                    shadow = Shadow(
                        color = Color(preset.strokeColorArgb),
                        offset = Offset(1.5f, 2f),
                        blurRadius = 3f
                    )
                )
            )
        }
    }
}
