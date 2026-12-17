package dev.localmind.ui.nav

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import dev.localmind.AppContainer
import dev.localmind.ui.chat.ChatScreen
import dev.localmind.ui.chat.ChatViewModel
import dev.localmind.ui.code.CodeScreen
import dev.localmind.ui.code.CodeViewModel
import dev.localmind.ui.files.FilesScreen
import dev.localmind.ui.files.FilesViewModel
import dev.localmind.ui.models.ModelsScreen
import dev.localmind.ui.models.ModelsViewModel
import dev.localmind.ui.onboarding.OnboardingScreen
import dev.localmind.ui.settings.SettingsScreen
import dev.localmind.ui.settings.SettingsViewModel
import dev.localmind.ui.theme.LM
import dev.localmind.ui.web.WebScreen
import dev.localmind.ui.web.WebViewModel

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    Chat("chat", "Chat", Icons.Filled.Chat),
    Files("files", "Files", Icons.Filled.Folder),
    Web("web", "Web", Icons.Filled.Public),
    Code("code", "Code", Icons.Filled.Build),
    Models("models", "Model", Icons.Filled.Storage),
}

/** ViewModels are hoisted here so a run keeps streaming while the user looks at
 *  another tab — the loop lives in the view model, not the composable. */
@Composable
fun AppRoot(container: AppContainer) {
    val context = LocalContext.current
    val chatVm: ChatViewModel = viewModel(factory = vmFactory { ChatViewModel(container, context) })
    val filesVm: FilesViewModel = viewModel(factory = vmFactory { FilesViewModel(container, context) })
    val webVm: WebViewModel = viewModel(factory = vmFactory { WebViewModel(container) })
    val codeVm: CodeViewModel = viewModel(factory = vmFactory { CodeViewModel(container) })
    val modelsVm: ModelsViewModel = viewModel(factory = vmFactory { ModelsViewModel(container) })
    val settingsVm: SettingsViewModel = viewModel(factory = vmFactory { SettingsViewModel(container) })

    val scope = rememberCoroutineScope()
    val settings by container.settings.settings.collectAsState(initial = dev.localmind.data.settings.AppSettings())
    var showSettings by remember { mutableStateOf(false) }
    // null until the stored value has been read: showing onboarding for one
    // frame to a returning user is worse than an empty canvas for one frame.
    var onboardingDone by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(settings.onboardingDone) {
        if (onboardingDone == null) onboardingDone = settings.onboardingDone
    }

    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) filesVm.onFolderPicked(uri)
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (onboardingDone == null) {
        Box(Modifier.fillMaxSize().background(LM.colors.canvas))
        return
    }

    if (onboardingDone == false) {
        OnboardingScreen(
            hasFolder = settings.workspaceUri?.isNotBlank() == true,
            onPickFolder = { folderPicker.launch(null) },
            onDownloadModel = {
                onboardingDone = true
                scope.launch { container.settings.setOnboardingDone(true) }
                navController.navigate(Destination.Models.route)
            },
            onStart = {
                onboardingDone = true
                scope.launch { container.settings.setOnboardingDone(true) }
            },
        )
        return
    }

    if (showSettings) {
        val state by settingsVm.state.collectAsState()
        Column(Modifier.fillMaxSize().background(LM.colors.canvas)) {
            // Back to chat is the only exit; the tab bar is hidden on purpose so
            // settings reads as a modal, not a sixth tab.
            SettingsHeader(onBack = { showSettings = false })
            Box(Modifier.weight(1f)) {
                SettingsScreen(
                    state = state,
                    onAutoWrite = settingsVm::setAutoWrite,
                    onConfirmDelete = settingsVm::setConfirmDelete,
                    onConfirmShare = settingsVm::setConfirmShare,
                    onAllowNetwork = settingsVm::setAllowNetwork,
                    onThinking = settingsVm::setThinking,
                    onLiteMode = settingsVm::setLiteMode,
                    onContextSize = settingsVm::setContextSize,
                    onExportAudit = settingsVm::exportAudit,
                    onClearAudit = settingsVm::clearAudit,
                    onWipe = settingsVm::wipeData,
                )
            }
        }
        return
    }

    val chatState by chatVm.state.collectAsState()
    val filesState by filesVm.state.collectAsState()
    val webState by webVm.state.collectAsState()
    val codeState by codeVm.state.collectAsState()
    val modelsState by modelsVm.state.collectAsState()

    Column(Modifier.fillMaxSize().background(LM.colors.canvas)) {
        Box(Modifier.weight(1f)) {
            NavHost(navController = navController, startDestination = Destination.Chat.route) {
                composable(Destination.Chat.route) {
                    ChatScreen(
                        state = chatState,
                        onInputChange = chatVm::onInputChange,
                        onSend = chatVm::send,
                        onStop = chatVm::stop,
                        onToggleThinking = chatVm::toggleThinking,
                        onConfirm = chatVm::answerConfirm,
                        onPreview = chatVm::answerPreview,
                        onUndo = chatVm::undoLastWrite,
                        onOpenSettings = { showSettings = true },
                    )
                }
                composable(Destination.Files.route) {
                    FilesScreen(
                        state = filesState,
                        onPickFolder = filesVm::onFolderPicked,
                        onOpen = filesVm::open,
                        onUp = filesVm::up,
                        onAttach = filesVm::attachToChat,
                        onDelete = filesVm::delete,
                        onSelect = filesVm::select,
                    )
                }
                composable(Destination.Web.route) {
                    WebScreen(
                        state = webState,
                        onUrlChange = webVm::onUrlChange,
                        onOpen = { webVm.open() },
                        onAddToChat = webVm::addToChat,
                    )
                }
                composable(Destination.Code.route) {
                    CodeScreen(
                        state = codeState,
                        onPathChange = codeVm::onPathChange,
                        onDiffChange = codeVm::onDiffChange,
                        onPreview = codeVm::preview,
                        onApply = codeVm::apply,
                        onReset = codeVm::reset,
                    )
                }
                composable(Destination.Models.route) {
                    ModelsScreen(
                        state = modelsState,
                        onDownload = modelsVm::download,
                        onCancel = modelsVm::cancelDownload,
                        onActivate = modelsVm::activate,
                        onDelete = modelsVm::delete,
                        onImport = modelsVm::import,
                    )
                }
            }
        }

        NavigationBar(containerColor = LM.colors.surface, tonalElevation = 0.dp) {
            for (destination in Destination.entries) {
                val selected = currentRoute?.hierarchy?.any { it.route == destination.route } == true
                NavigationBarItem(
                    selected = selected,
                    onClick = {
                        navController.navigate(destination.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                    },
                    icon = {
                        Icon(
                            destination.icon,
                            contentDescription = destination.label,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    label = { Text(destination.label, style = LM.type.caption) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = LM.colors.signal,
                        selectedTextColor = LM.colors.signal,
                        unselectedIconColor = LM.colors.text3,
                        unselectedTextColor = LM.colors.text3,
                        indicatorColor = LM.colors.surface2,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SettingsHeader(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 20.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "Back",
                tint = LM.colors.text2,
                modifier = Modifier.size(20.dp),
            )
        }
        Text("Settings", style = LM.type.heading, color = LM.colors.text)
    }
}

private fun <T : ViewModel> vmFactory(create: () -> T): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = create() as VM
    }
