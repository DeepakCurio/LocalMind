package dev.localmind.ui.nav

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import dev.localmind.AppContainer
import dev.localmind.data.settings.AppSettings
import dev.localmind.ui.browser.BrowserScreen
import dev.localmind.ui.browser.BrowserViewModel
import dev.localmind.ui.changes.ChangesScreen
import dev.localmind.ui.changes.ChangesViewModel
import dev.localmind.ui.chat.ChatScreen
import dev.localmind.ui.chat.ChatViewModel
import dev.localmind.ui.jobs.JobsScreen
import dev.localmind.ui.jobs.JobsViewModel
import dev.localmind.ui.models.ModelsScreen
import dev.localmind.ui.models.ModelsViewModel
import dev.localmind.ui.onboarding.OnboardingScreen
import dev.localmind.ui.project.ProjectScreen
import dev.localmind.ui.project.ProjectViewModel
import dev.localmind.ui.settings.SettingsScreen
import dev.localmind.ui.settings.SettingsViewModel
import dev.localmind.ui.common.Divider
import dev.localmind.ui.common.Space
import dev.localmind.ui.theme.LM
import dev.localmind.ui.theme.LMIcons
import kotlinx.coroutines.launch

private enum class Destination(val route: String, val label: String, val icon: ImageVector) {
    // The app's own icons. Material's core set has nothing for this product, and
    // borrowing it gave Chat a paper plane and Model an information "i".
    Chat("chat", "Chat", LMIcons.Chat),
    Project("project", "Project", LMIcons.Folder),
    Changes("changes", "Changes", LMIcons.Diff),
    Browser("browser", "Browser", LMIcons.Globe),
    Jobs("jobs", "Jobs", LMIcons.Terminal),
    Models("models", "Model", LMIcons.Chip),
}

/**
 * ViewModels are hoisted here so a task keeps running while the user looks at
 * another tab: the agent lives in the view model, not in a composable.
 */
@Composable
fun AppRoot(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val chatVm: ChatViewModel = viewModel(factory = vmFactory { ChatViewModel(container, context) })
    val projectVm: ProjectViewModel = viewModel(factory = vmFactory { ProjectViewModel(container, context) })
    val changesVm: ChangesViewModel = viewModel(factory = vmFactory { ChangesViewModel(container) })
    val browserVm: BrowserViewModel = viewModel(factory = vmFactory { BrowserViewModel(container) })
    val jobsVm: JobsViewModel = viewModel(factory = vmFactory { JobsViewModel(container) })
    val modelsVm: ModelsViewModel = viewModel(factory = vmFactory { ModelsViewModel(container, context) })
    val settingsVm: SettingsViewModel = viewModel(factory = vmFactory { SettingsViewModel(container, context) })

    val settings by container.settings.settings.collectAsState(initial = AppSettings())
    var showSettings by remember { mutableStateOf(false) }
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
        if (uri != null) projectVm.onFolderPicked(uri)
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Changes are proposed while the user is in Chat; refresh when they arrive.
    LaunchedEffect(currentRoute?.route) {
        if (currentRoute?.route == Destination.Changes.route) changesVm.refresh()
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
        val settingsState by settingsVm.state.collectAsState()
        Column(Modifier.fillMaxSize().background(LM.colors.canvas)) {
            SettingsHeader(onBack = { showSettings = false })
            Box(Modifier.weight(1f)) {
                SettingsScreen(
                    state = settingsState,
                    onAutoWrite = settingsVm::setAutoWrite,
                    onConfirmDelete = settingsVm::setConfirmDelete,
                    onConfirmShare = settingsVm::setConfirmShare,
                    onPatchApproval = settingsVm::setPatchApproval,
                    onNetwork = settingsVm::setNetwork,
                    onBrowserAutomation = settingsVm::setBrowserAutomation,
                    onThinking = settingsVm::setThinking,
                    onContext = settingsVm::setContext,
                    onGpuLayers = settingsVm::setGpuLayers,
                    onUnverifiedModels = settingsVm::setUnverified,
                    onExportAudit = settingsVm::exportAudit,
                    onClearAudit = settingsVm::clearAudit,
                    onUnloadModel = settingsVm::unloadModel,
                    onWipe = settingsVm::wipeData,
                )
            }
        }
        return
    }

    val chatState by chatVm.state.collectAsState()
    val projectState by projectVm.state.collectAsState()
    val changesState by changesVm.state.collectAsState()
    val browserState by browserVm.state.collectAsState()
    val jobsState by jobsVm.state.collectAsState()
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
                        onConfirm = chatVm::answerConfirm,
                        onPreview = chatVm::answerPreview,
                        onUndo = chatVm::undoLastWrite,
                        onOpenSettings = { showSettings = true },
                        onAttach = chatVm::attach,
                        onPickModel = chatVm::loadModel,
                        onEffort = chatVm::setEffort,
                        onRemoveAttachment = chatVm::clearAttachment,
                    )
                }
                composable(Destination.Project.route) {
                    ProjectScreen(
                        state = projectState,
                        onPickFolder = projectVm::onFolderPicked,
                        onQueryChange = projectVm::onQueryChange,
                        onAttach = projectVm::attach,
                        onRefresh = projectVm::refresh,
                    )
                }
                composable(Destination.Changes.route) {
                    ChangesScreen(
                        state = changesState,
                        onApply = changesVm::apply,
                        onDiscard = changesVm::discard,
                        onUndo = changesVm::undo,
                    )
                }
                composable(Destination.Browser.route) {
                    BrowserScreen(
                        state = browserState,
                        onUrlChange = browserVm::onUrlChange,
                        onResearch = browserVm::research,
                        onOpenControlled = browserVm::openControlled,
                        onClick = browserVm::click,
                        onAddToChat = browserVm::addToChat,
                        onClosePage = browserVm::closePage,
                        onApproval = browserVm::answerApproval,
                    )
                }
                composable(Destination.Jobs.route) {
                    JobsScreen(
                        state = jobsState,
                        onRefresh = jobsVm::refresh,
                        onRunTree = jobsVm::runLocalTree,
                        onCancel = jobsVm::cancel,
                    )
                }
                composable(Destination.Models.route) {
                    ModelsScreen(
                        state = modelsState,
                        onDownload = modelsVm::download,
                        onCancel = modelsVm::cancelDownload,
                        onVerify = modelsVm::verify,
                        onActivate = modelsVm::activate,
                        onDelete = modelsVm::delete,
                        onImport = modelsVm::import,
                        onUnload = modelsVm::unload,
                        onClearError = modelsVm::clearError,
                        onRetry = modelsVm::retryLast,
                        onAcceptUnverified = modelsVm::acceptUnverified,
                        onDeclineUnverified = modelsVm::declineUnverified,
                        onDirectUrlChange = modelsVm::onDirectUrlChange,
                        onDownloadUrl = { modelsVm.downloadFromUrl(modelsState.directUrl) },
                    )
                }
            }
        }

        BottomBar(
            currentRoute = currentRoute,
            onSelect = { destination ->
                navController.navigate(destination.route) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            },
        )
    }
}

/**
 * Six destinations, one row, no Material navigation bar.
 *
 * A NavigationBar with a pill indicator is the most recognisable "default
 * Android app" shape there is; this is a flat row with a selected state that is
 * colour plus weight, so the icons carry the identity instead of the chrome.
 */
@Composable
private fun BottomBar(
    currentRoute: androidx.navigation.NavDestination?,
    onSelect: (Destination) -> Unit,
) {
    Column {
        Divider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(LM.colors.surface)
                .padding(horizontal = Space.xs, vertical = Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (destination in Destination.entries) {
                val selected = currentRoute?.hierarchy?.any { it.route == destination.route } == true
                val tint = if (selected) LM.colors.signal else LM.colors.text3
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) LM.colors.surface2 else Color.Transparent)
                        .clickable { onSelect(destination) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        destination.icon,
                        contentDescription = destination.label,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        destination.label,
                        style = LM.type.caption,
                        color = tint,
                        maxLines = 1,
                    )
                }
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
