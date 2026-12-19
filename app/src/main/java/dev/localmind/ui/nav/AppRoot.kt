package dev.localmind.ui.nav

import dev.localmind.ui.common.StatePill
import dev.localmind.ui.common.SectionLabel
import dev.localmind.ui.common.IconAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.DrawerValue
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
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

    val chatState by chatVm.state.collectAsState()
    val projectState by projectVm.state.collectAsState()
    val changesState by changesVm.state.collectAsState()
    val browserState by browserVm.state.collectAsState()
    val jobsState by jobsVm.state.collectAsState()
    val modelsState by modelsVm.state.collectAsState()

    val drawer = rememberDrawerState(DrawerValue.Closed)

    ModalNavigationDrawer(
        drawerState = drawer,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        drawerContent = {
            ModalDrawerSheet(
                // 70% of the width: wide enough for a chat title, narrow enough
                // that the transcript stays visible behind the scrim.
                modifier = Modifier.fillMaxWidth(0.7f),
                drawerContainerColor = LM.colors.surface,
                drawerContentColor = LM.colors.text,
            ) {
                DrawerContent(
                    conversations = chatState.conversations,
                    currentChatId = chatState.currentChatId,
                    onNewChat = {
                        chatVm.newChat()
                        scope.launch { drawer.close() }
                    },
                    onOpenChat = { id ->
                        chatVm.openChat(id)
                        navController.navigate(Destination.Chat.route) { launchSingleTop = true }
                        scope.launch { drawer.close() }
                    },
                    onDeleteChat = chatVm::deleteChat,
                    onDestination = { destination ->
                        navController.navigate(destination.route) {
                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                            launchSingleTop = true
                            restoreState = true
                        }
                        scope.launch { drawer.close() }
                    },
                    onSettings = {
                        showSettings = true
                        scope.launch { drawer.close() }
                    },
                )
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(LM.colors.canvas)) {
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
                        onOpenDrawer = { scope.launch { drawer.open() } },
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

            // Every screen other than the chat needs one way back to it.
            if (currentRoute?.route != Destination.Chat.route) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(18.dp)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(LM.colors.surface2)
                        .border(1.dp, LM.colors.line2, CircleShape)
                        .clickable {
                            navController.navigate(Destination.Chat.route) { launchSingleTop = true }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        LMIcons.Chat,
                        contentDescription = "Back to chat",
                        tint = LM.colors.signal,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/**
 * The drawer: a new chat, the saved ones, then the work surfaces and Settings.
 *
 * It replaced a six-item bottom bar. A bottom bar gives every destination equal
 * weight forever; a drawer gives the chat the screen and puts the rest one tap
 * away, which is the shape of every chat product people already know.
 */
@Composable
private fun DrawerContent(
    conversations: List<dev.localmind.ui.chat.ChatConversation>,
    currentChatId: String,
    onNewChat: () -> Unit,
    onOpenChat: (String) -> Unit,
    onDeleteChat: (String) -> Unit,
    onDestination: (Destination) -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = Space.m)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = Space.xl, bottom = Space.m, start = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("LocalMind", style = LM.type.heading, color = LM.colors.text, modifier = Modifier.weight(1f))
            StatePill("on-device", LM.colors.ok)
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(LM.colors.signalSoft)
                .border(1.dp, LM.colors.signalLine, RoundedCornerShape(12.dp))
                .clickable(onClick = onNewChat)
                .padding(horizontal = Space.m, vertical = Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(LMIcons.Plus, contentDescription = null, tint = LM.colors.signal, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Space.s))
            Text("New chat", style = LM.type.button, color = LM.colors.signal)
        }

        SectionLabel("Chats", trailing = if (conversations.isEmpty()) null else "${conversations.size}")
        LazyColumn(Modifier.weight(1f)) {
            items(conversations, key = { it.id }) { conversation ->
                val selected = conversation.id == currentChatId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) LM.colors.surface2 else Color.Transparent)
                        .clickable { onOpenChat(conversation.id) }
                        .padding(start = Space.m, end = Space.xs, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        conversation.title,
                        style = LM.type.body,
                        color = if (selected) LM.colors.text else LM.colors.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "\u00d7",
                        style = LM.type.caption,
                        color = LM.colors.text3,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onDeleteChat(conversation.id) }
                            .padding(horizontal = Space.s, vertical = Space.xs),
                    )
                }
            }
        }

        Divider()
        SectionLabel("Workspace")
        for (destination in Destination.entries.filter { it != Destination.Chat }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onDestination(destination) }
                    .padding(horizontal = Space.m, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(destination.icon, contentDescription = null, tint = LM.colors.text3, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Space.m))
                Text(destination.label, style = LM.type.body, color = LM.colors.text)
            }
        }

        Divider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onSettings)
                .padding(horizontal = Space.m, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Filled.Settings,
                contentDescription = null,
                tint = LM.colors.text3,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(Space.m))
            Text("Settings", style = LM.type.body, color = LM.colors.text)
        }
        Spacer(Modifier.height(Space.l))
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
