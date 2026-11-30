package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.PreviewScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.screens.VideosScreen
import com.example.ui.theme.ForgeGold
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutlineSpecular
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.ToonForgeTheme
import com.example.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_GALLERY_TAB = "extra_open_gallery_tab"
    }

    private var openGalleryNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDeepLinkIntent(intent)
        setContent {
            ToonForgeTheme {
                ToonForgeApp(openGalleryNonce = openGalleryNonce)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    private fun handleDeepLinkIntent(targetIntent: Intent?) {
        if (targetIntent?.getBooleanExtra(EXTRA_OPEN_GALLERY_TAB, false) == true) {
            targetIntent.removeExtra(EXTRA_OPEN_GALLERY_TAB)
            openGalleryNonce++
        }
    }
}

@Composable
fun ToonForgeApp(
    openGalleryNonce: Int = 0,
    viewModel: MainViewModel = viewModel()
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()

    val startupNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { _ -> }
    )

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                startupNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(openGalleryNonce) {
        if (openGalleryNonce > 0) {
            selectedTab = 3
            viewModel.refreshVideos()
        }
    }

    LaunchedEffect(uiMessage) {
        val msg = uiMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearMessage()
        }
    }

    // Return to Studio tab on back press from secondary tabs
    if (selectedTab != 0) {
        BackHandler { selectedTab = 0 }
    }

    progress.fallbackPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissFallbackPrompt() },
            containerColor = StudioSurface,
            title = {
                Text(
                    text = "${prompt.failedProvider.displayName} Failed",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${prompt.failedProvider.displayName} failed on scene ${prompt.failedSceneNumber}. Use another voice for the WHOLE video?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = prompt.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    prompt.availableAlternatives.forEach { alt ->
                        val label = buildString {
                            append("Use ${alt.displayName}")
                            alt.badge?.let { append(" ($it)") }
                        }
                        Button(
                            onClick = { viewModel.retryWithAlternativeProvider(prompt, alt) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ForgeGold,
                                contentColor = StudioObsidian
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("fallback_use_${alt.storageKey}")
                        ) {
                            Text(label, fontWeight = FontWeight.Bold, color = StudioObsidian)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(viewModel.buildDiagnosticLogText()))
                        viewModel.notifyMessage("Copied diagnostic log (no API keys included)")
                    },
                    modifier = Modifier.testTag("fallback_copy_log_button")
                ) {
                    Text("Copy log")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.dismissFallbackPrompt() },
                    modifier = Modifier.testTag("fallback_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    progress.safe3dFallbackPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissSafe3dFallbackPrompt() },
            containerColor = StudioSurface,
            title = {
                Text(
                    text = "3D Render Failed (${prompt.failedTier.shortLabel})",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Nagka-problema ang 3D rendering sa scene ${prompt.sceneNumber}. Gusto mo bang i-retry gamit ang ${prompt.suggestedTier.displayName} (at tandaan ito para sa device na ito)?",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = prompt.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Button(
                        onClick = { viewModel.retryWithSafe3dTier(prompt) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ForgeGold,
                            contentColor = StudioObsidian
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("safe_3d_retry_button")
                    ) {
                        Text(
                            text = "Retry in Safe 3D mode (${prompt.suggestedTier.shortLabel})",
                            fontWeight = FontWeight.Bold,
                            color = StudioObsidian
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clipboardManager.setText(AnnotatedString(viewModel.buildDiagnosticLogText()))
                        viewModel.notifyMessage("Copied diagnostic log (no API keys included)")
                    },
                    modifier = Modifier.testTag("safe_3d_copy_log_button")
                ) {
                    Text("Copy log")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.dismissSafe3dFallbackPrompt() },
                    modifier = Modifier.testTag("safe_3d_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        )
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            Column {
                HorizontalDivider(
                    thickness = 0.8.dp,
                    color = StudioOutlineSpecular.copy(alpha = 0.75f)
                )
                NavigationBar(
                    containerColor = Color(0xFF0A0C12),
                    tonalElevation = 0.dp
                ) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = ForgeGold,
                        selectedTextColor = ForgeGold,
                        indicatorColor = ForgeGold.copy(alpha = 0.16f),
                        unselectedIconColor = TextSecondary,
                        unselectedTextColor = TextSecondary
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == 0) Icons.Rounded.AutoFixHigh else Icons.Outlined.AutoFixHigh,
                                contentDescription = "Studio"
                            )
                        },
                        label = { Text("Studio", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_studio")
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == 1) Icons.Rounded.Slideshow else Icons.Outlined.Slideshow,
                                contentDescription = "Preview"
                            )
                        },
                        label = { Text("Preview", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_preview")
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = {
                            selectedTab = 2
                            viewModel.refreshGlbModels()
                        },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == 2) Icons.Rounded.ViewInAr else Icons.Outlined.ViewInAr,
                                contentDescription = "Models"
                            )
                        },
                        label = { Text("Models", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_models")
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = {
                            selectedTab = 3
                            viewModel.refreshVideos()
                        },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == 3) Icons.Rounded.VideoLibrary else Icons.Outlined.VideoLibrary,
                                contentDescription = "Videos"
                            )
                        },
                        label = { Text("Videos", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_videos")
                    )
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        icon = {
                            Icon(
                                imageVector = if (selectedTab == 4) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                contentDescription = "Settings"
                            )
                        },
                        label = { Text("Settings", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_settings")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> StudioScreen(
                    viewModel = viewModel,
                    onOpenVideosTab = {
                        selectedTab = 3
                        viewModel.refreshVideos()
                    },
                    onOpenSettingsTab = {
                        selectedTab = 4
                    },
                    onOpenPreviewTab = {
                        selectedTab = 1
                    }
                )
                1 -> PreviewScreen(
                    viewModel = viewModel,
                    onOpenStudioTab = { selectedTab = 0 }
                )
                2 -> ModelsScreen(viewModel = viewModel)
                3 -> VideosScreen(viewModel = viewModel)
                4 -> SettingsScreen(viewModel = viewModel)
            }
        }
    }
}
