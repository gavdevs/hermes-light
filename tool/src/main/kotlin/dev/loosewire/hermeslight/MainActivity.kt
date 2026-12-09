package dev.loosewire.hermeslight

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightConnectivity
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.apps.LightAppList
import com.thelightphone.sdk.rememberContentPickerLauncher
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeColors
import dev.loosewire.hermeslight.data.FileProfileStorage
import dev.loosewire.hermeslight.data.KeystoreCipher
import dev.loosewire.hermeslight.data.ProfileStore
import dev.loosewire.hermeslight.hw.ThreadWheelViewModel
import dev.loosewire.hermeslight.hw.WheelDiagnostics
import dev.loosewire.hermeslight.net.Endpoint
import dev.loosewire.hermeslight.ui.AttachmentSheet
import dev.loosewire.hermeslight.ui.AuthModeUi
import dev.loosewire.hermeslight.ui.BotRowUi
import dev.loosewire.hermeslight.ui.BotsActions
import dev.loosewire.hermeslight.ui.BotsScreen
import dev.loosewire.hermeslight.ui.BotsUi
import dev.loosewire.hermeslight.ui.ComposerEditor
import dev.loosewire.hermeslight.ui.DiagnosticsScreen
import dev.loosewire.hermeslight.ui.HomeActions
import dev.loosewire.hermeslight.ui.HomeScreen
import dev.loosewire.hermeslight.ui.HomeUi
import dev.loosewire.hermeslight.ui.HomeWheelFocus
import dev.loosewire.hermeslight.ui.MenuActions
import dev.loosewire.hermeslight.ui.MenuScreen
import dev.loosewire.hermeslight.ui.MenuUi
import dev.loosewire.hermeslight.ui.ModelSelectorSheet
import dev.loosewire.hermeslight.ui.PromptActionsSheet
import dev.loosewire.hermeslight.ui.PromptActionsUi
import dev.loosewire.hermeslight.ui.ProviderUi
import dev.loosewire.hermeslight.ui.QuestionEditor
import dev.loosewire.hermeslight.ui.SessionsActions
import dev.loosewire.hermeslight.ui.SessionsScreen
import dev.loosewire.hermeslight.ui.SessionsUi
import dev.loosewire.hermeslight.ui.SettingsActions
import dev.loosewire.hermeslight.ui.SettingsScreen
import dev.loosewire.hermeslight.ui.SettingsUi
import dev.loosewire.hermeslight.ui.SetupActions
import dev.loosewire.hermeslight.ui.SetupScreen
import dev.loosewire.hermeslight.ui.SetupUi
import dev.loosewire.hermeslight.ui.ThreadActions
import dev.loosewire.hermeslight.ui.ThreadPosition
import dev.loosewire.hermeslight.ui.ThreadScreen
import dev.loosewire.hermeslight.ui.ThreadWheelFocus
import dev.loosewire.hermeslight.ui.common.LocalScreenWheel
import dev.loosewire.hermeslight.ui.rememberConversationWheelFocus
import dev.loosewire.hermeslight.voice.hasRecordAudioPermission
import dev.loosewire.hermeslight.voice.rememberRecordAudioPermissionLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The SDK owns the Android activity and generated manifest. */
@InitialScreen
class MainActivity(
    activity: SealedLightActivity,
) : LightScreen<Unit, ThreadWheelViewModel>(activity) {
    override val viewModelClass = ThreadWheelViewModel::class.java

    override fun createViewModel() = ThreadWheelViewModel()

    private val voice = VoiceAccessState()
    private val position = PositionCapture()
    private val controller by lazy {
        AppController(
            ProfileStore(FileProfileStorage(lightContext.filesDir), KeystoreCipher()),
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }

    override fun willShow() {
        position.shownRevision++
        controller.resume()
        controller.threadShown()
    }

    override fun willHide() {
        voice.cancelQuestionEntry?.invoke()
        voice.gesture++
        controller.cancelVoice()
        controller.threadHidden()
    }

    override fun onAppPause() {
        voice.cancelQuestionEntry?.invoke()
        voice.gesture++
        controller.pause()
    }

    override fun onScreenDestroy() = controller.close()

    @Composable
    override fun Content() =
        Surface(controller, Route.Home, position, viewModel, voice, lightContext.connectivity) { lightContext.appAccess.apps }
}

/** Kept by the SDK screen instance while a child covers its composition. */
private class PositionCapture {
    var shownRevision by mutableIntStateOf(0)
}

/** Shared across the screen stack: a denied grant must not reopen the sheet on every hold. */
private class VoiceAccessState {
    var requested = false
    var gesture = 0
    var cancelQuestionEntry: (() -> Unit)? = null

    /** Wheel counters plus microphone and BrightControl state, filled when Diagnostics opens. */
    var diagnosticsDetails by mutableStateOf<String?>(null)
}

private class DestinationScreen(
    activity: SealedLightActivity,
    private val controller: AppController,
    private val route: Route,
    private val voice: VoiceAccessState,
) : LightScreen<Unit, ThreadWheelViewModel>(activity) {
    override val viewModelClass = ThreadWheelViewModel::class.java

    override fun createViewModel() = ThreadWheelViewModel()

    private val position = PositionCapture()

    override fun willShow() {
        position.shownRevision++
        controller.resume()
        if (route == Route.Menu) controller.menuShown()
        if (route == Route.Sessions) controller.sessionsShown()
        if (route == Route.Thread) controller.threadShown()
        if (route == Route.Settings) controller.settingsShown()
    }

    override fun willHide() {
        voice.gesture++
        voice.cancelQuestionEntry?.invoke()
        controller.cancelVoice()
        if (route == Route.Menu) controller.menuHidden()
        if (route == Route.Thread) controller.threadHidden()
        if (route == Route.Bots) controller.botsHidden()
        if (route == Route.Settings) controller.settingsHidden()
    }

    override fun onAppPause() {
        voice.gesture++
        voice.cancelQuestionEntry?.invoke()
        controller.pause()
    }

    @Composable
    override fun Content() =
        Surface(controller, route, position, viewModel, voice, lightContext.connectivity) { lightContext.appAccess.apps }
}

private fun SimpleLightScreen<Unit>.open(
    controller: AppController,
    from: Route,
    route: Route,
    voice: VoiceAccessState,
) {
    route.openFrom(
        from = from,
        back = { goBack() },
        forward = { destination ->
            if (destination == Route.Bots) controller.loadBots()
            navigateTo({ DestinationScreen(it, controller, destination, voice) })
        },
    )
}

@Composable
private fun SimpleLightScreen<Unit>.Surface(
    controller: AppController,
    route: Route,
    position: PositionCapture,
    wheel: ThreadWheelViewModel,
    voice: VoiceAccessState,
    connectivity: LightConnectivity,
    appList: () -> LightAppList,
) {
    val state by controller.state.collectAsState()
    LaunchedEffect(controller, position.shownRevision) {
        connectivity.observeDefaultNetworkAvailable().collect {
            controller.onNetworkAvailable()
        }
    }
    val diagnosticsRevision by controller.diagnostics.revision.collectAsState()
    val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    var diagnosticsOpen by remember { mutableStateOf(false) }
    val diagnosticsEvents =
        remember(diagnosticsRevision, diagnosticsOpen) {
            if (diagnosticsOpen) controller.diagnostics.snapshot() else emptyList()
        }
    val diagnosticLines = remember(diagnosticsEvents) { diagnosticsEvents.takeLast(20).map { it.line() } }
    val diagnosticsReport =
        remember(diagnosticsRevision, diagnosticsOpen, state.endpoint) {
            if (diagnosticsOpen) {
                controller.diagnostics.report(appVersion, state.endpoint)
            } else {
                ""
            }
        }
    val back: () -> Unit = { if (route != Route.Home) goBack() }
    val setup: () -> Unit = { if (route != Route.Setup) open(controller, route, Route.Setup, voice) }
    val menu: () -> Unit = { open(controller, route, Route.Menu, voice) }
    var composing by remember(state.selectedSession, state.profileVersion) { mutableStateOf(false) }
    var attaching by remember(state.selectedSession, state.profileVersion) { mutableStateOf(false) }
    var choosingModel by remember(state.selectedSession, state.profileVersion) { mutableStateOf(false) }
    var questionFlow by remember(state.selectedSession, state.profileVersion) { mutableStateOf<QuestionEntryFlow?>(null) }
    var questionIndex by remember(state.selectedSession, state.profileVersion) { mutableIntStateOf(0) }
    DisposableEffect(questionFlow) {
        val held = questionFlow
        val cancel = {
            held?.clear()
            questionFlow = null
        }
        voice.cancelQuestionEntry = cancel
        onDispose {
            held?.clear()
            if (voice.cancelQuestionEntry === cancel) voice.cancelQuestionEntry = null
        }
    }
    var pickerOwner by remember { mutableStateOf<Triple<String, Boolean, Int>?>(null) }
    val picker =
        rememberContentPickerLauncher { result ->
            val owner = pickerOwner
            pickerOwner = null
            result.fold(
                onSuccess = { content ->
                    if (owner != null && content != null && owner.third == state.profileVersion) {
                        controller.attach(owner.first, content, owner.second)
                    }
                },
                onFailure = { controller.attachmentPickerFailed(it.message ?: "Content picker failed") },
            )
        }
    val voiceLevel by controller.voiceLevel.collectAsState()
    val voicePartial by controller.voicePartial.collectAsState()
    val permissionLauncher = rememberRecordAudioPermissionLauncher()
    val scope = rememberCoroutineScope()
    DisposableEffect(state.selectedSession, state.profileVersion) {
        onDispose {
            voice.gesture++
            controller.cancelVoice()
        }
    }
    val thread =
        remember(state) { state.threadUi() }.copy(
            voiceLevel = voiceLevel,
            voicePartial = voicePartial,
        )
    val conversationFocus = rememberConversationWheelFocus(thread, state.profileVersion)
    LaunchedEffect(state.sessionsRequired) {
        if (state.sessionsRequired) {
            controller.consumeSessionsRequest()
            open(controller, route, Route.Sessions, voice)
        }
    }
    LaunchedEffect(state.startupRoute) {
        if (route == Route.Home) {
            state.startupRoute?.let { destination ->
                controller.startupShown()
                open(controller, route, destination, voice)
            }
        }
    }

    fun requestVoice(onTranscript: ((String) -> Unit)? = null) {
        val gesture = ++voice.gesture
        scope.launch {
            val granted = hasRecordAudioPermission()
            if (gesture != voice.gesture) return@launch
            if (!granted) {
                controller.voicePermissionDenied()
                if (!voice.requested && permissionLauncher != null) {
                    voice.requested = true
                    permissionLauncher.launch()
                }
            } else {
                controller.startVoice(onTranscript)
            }
        }
    }

    fun openDiagnostics() {
        voice.diagnosticsDetails = null
        diagnosticsOpen = true
        scope.launch {
            val granted = hasRecordAudioPermission()
            val installed =
                try {
                    if (appList().installed().any { it.packageName == "com.gios.lightcontrol" }) "yes" else "no"
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    "unavailable"
                }
            val counters = WheelDiagnostics.snapshot()
            voice.diagnosticsDetails =
                "clicks: ${counters.clicks} · turns: ${counters.turns}\n" +
                "mic granted: ${if (granted) "yes" else "no"} · BrightControl installed: $installed" +
                if (counters.clicks == 0) {
                    "\nFix: BrightControl → dev.loosewire.hermeslight → Off / hands-off"
                } else {
                    ""
                }
        }
    }

    val threadActions =
        ThreadActions(
            onLoadOlder = controller::loadOlder,
            onLoadNewer = controller::loadNewer,
            onPositionChanged = { point: ThreadPosition ->
                val row = point.messageId.substringBefore(':').toIntOrNull()
                if (row != null) state.selectedSession?.let { controller.rememberPosition(it, row, point.offsetPx) }
            },
            onBack = back,
            onLongBack = if (route == Route.Thread) menu else setup,
            onMenu = { open(controller, route, requireNotNull(Route.Thread.leadingDestination), voice) },
            onDraftChange = { text -> state.selectedSession?.let { controller.editDraft(it, text) } },
            onSubmit = { text ->
                state.selectedSession?.let {
                    controller.editDraft(it, text)
                    controller.submit(it, text)
                }
            },
            onAction = { action ->
                if (action == "compose") {
                    if (route == Route.Home) {
                        conversationFocus.home.value = HomeWheelFocus.Composer
                    } else {
                        conversationFocus.thread.value = ThreadWheelFocus.Composer
                    }
                    composing = true
                } else if (action == "attach") {
                    attaching = true
                } else if (action.startsWith("clarify:") && (action.endsWith(":type") || action.endsWith(":enter"))) {
                    state.selectedSession?.let { session ->
                        val entries = controller.questionEntries(session, action)
                        if (entries.isNotEmpty()) {
                            questionFlow = QuestionEntryFlow(entries)
                            questionIndex = 0
                        }
                    }
                } else if (route == Route.Home && (action.startsWith("approval:") || action.startsWith("clarify:"))) {
                    open(controller, route, Route.Thread, voice)
                } else {
                    state.selectedSession?.let {
                        controller.activate(it, action) {
                            if (route != Route.Thread) open(controller, route, Route.Thread, voice)
                        }
                    }
                }
            },
            onHoldStart = { requestVoice() },
            onHoldEnd = {
                voice.gesture++
                controller.releaseVoice()
            },
            onHoldCancel = {
                voice.gesture++
                controller.cancelVoice()
            },
            onPickAttachment = { photo ->
                attaching = false
                val session = state.selectedSession
                when {
                    session == null -> controller.attachmentPickerFailed("Choose a session before attaching")
                    picker == null -> controller.attachmentPickerFailed("Content picker unavailable")
                    pickerOwner != null -> controller.attachmentPickerFailed("Content picker is already open")
                    else -> {
                        pickerOwner = Triple(session, photo, state.profileVersion)
                        picker.launch(if (photo) "image/*" else "*/*")
                    }
                }
            },
            onRemoveAttachment = { id -> state.selectedSession?.let { controller.removeAttachment(it, id) } },
            onDiagnostics = { openDiagnostics() },
            onPromptActions = { message ->
                state.selectedSession?.let { session ->
                    message.id
                        .takeIf { it.startsWith("prompt:") }
                        ?.removePrefix("prompt:")
                        ?.let { controller.showPromptActions(session, it) }
                }
            },
            onClosePromptActions = controller::closePromptActions,
            onOpenModels = {
                choosingModel = true
                controller.loadModels()
            },
            onSelectModel = controller::selectModel,
            onConfirmModel = controller::confirmModel,
            readFile = controller::readFile,
        )
    LightTheme(colors = LightThemeColors.Dark) {
        CompositionLocalProvider(LocalScreenWheel provides wheel) {
            when {
                diagnosticsOpen ->
                    DiagnosticsScreen(
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE,
                        endpointHost = diagnosticEndpointHost(state.endpoint),
                        eventLines = diagnosticLines,
                        eventCount = diagnosticsEvents.size,
                        details = voice.diagnosticsDetails,
                        sending = state.diagnosticsSending,
                        feedback = state.diagnosticsFeedback,
                        report = diagnosticsReport,
                        onSend = { controller.sendDiagnostics(appVersion) },
                        onClose = { diagnosticsOpen = false },
                    )
                !state.initialized -> LightText("connecting…", LightTextVariant.Detail)
                questionFlow != null -> {
                    val flow = requireNotNull(questionFlow)
                    val entry = flow.entries[questionIndex]
                    androidx.compose.runtime.key(flow, questionIndex) {
                        QuestionEditor(
                            title = entry.question,
                            secure = entry.secure,
                            onSubmit = { value ->
                                flow.record(entry, value)
                                if (questionIndex + 1 < flow.entries.size) {
                                    questionIndex++
                                } else {
                                    state.selectedSession?.let { session ->
                                        flow.submit { controller.answerQuestionEntries(session, it) }
                                    }
                                    questionFlow = null
                                }
                            },
                            onCancel = {
                                flow.clear()
                                questionFlow = null
                            },
                            onHoldStart = { receive -> requestVoice(receive) },
                            onHoldEnd = threadActions.onHoldEnd,
                            onHoldCancel = threadActions.onHoldCancel,
                            voiceBusy = thread.voicePhase != dev.loosewire.hermeslight.ui.VoicePhase.Idle,
                        )
                    }
                }
                attaching -> AttachmentSheet(threadActions.onPickAttachment) { attaching = false }
                state.promptActions != null -> {
                    val sheet: PromptActionsUi = requireNotNull(state.promptActions)
                    PromptActionsSheet(
                        body = sheet.body,
                        deletable = sheet.deletable,
                        withheldReason = sheet.withheldReason,
                        retryable = sheet.retryable,
                        onDelete = {
                            sheet.sessionId?.let { controller.activate(it, "dismissFailed:${sheet.promptId}") }
                            controller.closePromptActions()
                        },
                        onRetry = {
                            sheet.sessionId?.let { controller.activate(it, "retry:${sheet.promptId}") }
                            controller.closePromptActions()
                        },
                        onClose = controller::closePromptActions,
                    )
                }
                choosingModel ->
                    ModelSelectorSheet(
                        state = thread.modelSelector,
                        onSelect = threadActions.onSelectModel,
                        onRefresh = controller::loadModels,
                        onConfirm = threadActions.onConfirmModel,
                        onClose = {
                            controller.dismissModels()
                            choosingModel = false
                        },
                    )
                composing ->
                    ComposerEditor(thread, threadActions) {
                        composing = false
                    }
                route == Route.Setup || !state.configured -> SetupForm(state, controller, back)
                state.startupLoading && route == Route.Home -> LightText("opening startup destination…", LightTextVariant.Detail)
                route == Route.Settings ->
                    SettingsScreen(
                        SettingsUi(
                            endpointHost = diagnosticEndpointHost(state.endpoint),
                            profile = state.connectionProfile ?: "default",
                            tokenPresent = state.tokenPresent,
                            prefs = state.prefs,
                            bots =
                                remember(state.bots) {
                                    state.bots.map {
                                        BotRowUi(
                                            id = it.id,
                                            name = it.name,
                                            source = it.source ?: "profile",
                                            profileId = it.profile,
                                            detail = botDetail(it.model, it.gatewayRunning, it.description),
                                        )
                                    }
                                },
                            botsLoading = state.botsLoading,
                            error = state.operationError,
                            version = appVersion,
                            usage = state.usage,
                        ),
                        SettingsActions(
                            onEditConnection = setup,
                            onStartup = controller::setStartup,
                            onLoadBots = controller::loadStartupBots,
                            onRefreshUsage = controller::refreshUsage,
                            onBack = back,
                        ),
                    )
                route == Route.Home ->
                    HomeScreen(
                        HomeUi(statusStrip = state.statusStripUi(), thread = thread),
                        HomeActions(
                            onOpenThread = {
                                if (state.selectedSession == null) {
                                    open(controller, route, Route.Sessions, voice)
                                } else {
                                    open(controller, route, Route.Thread, voice)
                                }
                            },
                            onOpenStatus = { session ->
                                if (session != null) controller.openSession(session)
                                open(controller, route, Route.Thread, voice)
                            },
                            onOpenMenu = { open(controller, route, Route.Menu, voice) },
                            onBack = back,
                            onLongBack = setup,
                            threadActions = threadActions,
                        ),
                        wheelState = conversationFocus,
                    )
                route == Route.Menu ->
                    MenuScreen(
                        MenuUi(
                            status = state.statusUi(),
                            model =
                                state.sessions
                                    .firstOrNull { it.id == state.selectedSession }
                                    ?.model
                                    ?.takeIf(String::isNotBlank)
                                    ?: state.menuSessions
                                        .firstOrNull { it.id == state.selectedSession }
                                        ?.model
                                        ?.takeIf(String::isNotBlank)
                                    ?: "",
                            sessionCount = state.menuCounts.sessions,
                            botCount = state.menuCounts.bots,
                            cronCount = state.menuCounts.cron,
                            cronSummary = state.menuCronSummary,
                            providerCount = state.authProviders.size,
                            diagnosticCount = controller.diagnostics.eventCount,
                            version = BuildConfig.VERSION_NAME,
                            recentSessions = state.sessionRows(System.currentTimeMillis(), state.menuSessions),
                            error = state.menuError,
                        ),
                        MenuActions(
                            onSessions = {
                                if (state.selectedBot != null) controller.showSessions()
                                open(controller, route, Route.Sessions, voice)
                            },
                            onBots = { open(controller, route, Route.Bots, voice) },
                            onSettings = { open(controller, route, Route.Settings, voice) },
                            onOpenSession = {
                                if (state.selectedBot != null) controller.showSessions()
                                controller.openSession(it)
                                open(controller, route, Route.Thread, voice)
                            },
                            onBack = back,
                            onReconnect = controller::reconnect,
                        ),
                    )
                route == Route.Sessions -> {
                    val rows =
                        remember(state.sessions, state.sessionsQuery, state.sessionsSearch, state.liveSessions) {
                            state.sessionRows(System.currentTimeMillis(), state.visibleSessions())
                        }
                    SessionsScreen(
                        SessionsUi(
                            sessions = rows,
                            profileId = state.selectedBot,
                            selectedSessionId = state.selectedSession,
                            hasMore = state.sessionsSearch == null && state.sessionsHaveMore,
                            loading = state.sessionsSearchLoading || (state.sessionsSearch == null && state.sessionsLoading),
                            loadError = state.operationError,
                            creating = state.creatingSession,
                            query = state.sessionsQuery,
                            totalCount = state.sessionSearchTotal(),
                            action = state.historyAction,
                            actionBusy = state.historyBusy,
                            actionError = state.historyError,
                            voicePhase = thread.voicePhase,
                            voiceLevel = voiceLevel,
                            voicePartial = voicePartial,
                            voiceFeedback = state.voiceFeedback,
                            status = state.statusUi(),
                        ),
                        SessionsActions(
                            onOpenSession = {
                                controller.openSession(it)
                                open(controller, route, Route.Thread, voice)
                            },
                            onNewSession = {
                                controller.createSession {
                                    open(controller, route, Route.Thread, voice)
                                }
                            },
                            onOpenBots = { open(controller, route, Route.Bots, voice) },
                            onLoadMore = { controller.loadSessions(reset = state.sessions.isEmpty()) },
                            onQueryChange = controller::searchSessions,
                            onShowActions = controller::showSessionActions,
                            onBeginRename = controller::beginSessionRename,
                            onBeginDelete = controller::beginSessionDelete,
                            onDismissActions = controller::dismissSessionActions,
                            onRename = controller::renameSession,
                            onConfirmDelete = controller::confirmSessionDelete,
                            onHoldStart = { requestVoice(it) },
                            onHoldEnd = threadActions.onHoldEnd,
                            onHoldCancel = threadActions.onHoldCancel,
                            onBack = back,
                            onLongBack = setup,
                        ),
                        entryRevision = position.shownRevision + state.sessionsRefreshRevision,
                    )
                }
                route == Route.Thread -> ThreadScreen(thread, threadActions, conversationFocus)
                route == Route.Bots ->
                    BotsScreen(
                        BotsUi(
                            bots =
                                state.bots.map {
                                    BotRowUi(
                                        id = it.id,
                                        name = it.name,
                                        source = it.source ?: "profile",
                                        profileId = it.profile,
                                        detail = botDetail(it.model, it.gatewayRunning, it.description),
                                        error = state.botErrors[it.id],
                                    )
                                },
                            selectedBotId = state.selectedBot,
                            loading = state.botsLoading,
                            openingBotId = state.openingBot,
                            loadError = state.operationError?.takeIf { state.botErrors.isEmpty() },
                            status = state.statusUi(),
                        ),
                        BotsActions(
                            onOpenBotSessions = {
                                controller.openBotSessions(it)
                                open(controller, route, Route.Sessions, voice)
                            },
                            onLoadBots = controller::loadBots,
                            onBack = back,
                            onLongBack = setup,
                        ),
                        entryRevision = position.shownRevision,
                    )
            }
        }
    }
}

@Composable
private fun SetupForm(
    state: AppState,
    controller: AppController,
    back: () -> Unit,
) {
    var endpoint by remember { mutableStateOf(state.endpoint) }
    var username by remember { mutableStateOf(state.username) }
    var password by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(if (state.passwordMode) AuthModeUi.Password else AuthModeUi.Token) }
    val initialVersion = remember { state.profileVersion }
    LaunchedEffect(state.profileVersion) {
        if (state.profileVersion > initialVersion) back()
    }
    val warning = Endpoint.parseOrNull(endpoint)?.cleartextWarning
    val providers = state.authProviders.map { ProviderUi(it.name, it.displayName, it.supportsPassword) }
    SetupScreen(
        SetupUi(
            endpoint = endpoint,
            username = username,
            mode = mode,
            token = token,
            password = password,
            providers = providers,
            providerStatus =
                listOfNotNull(
                    providers.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Providers: ") { it.label },
                    warning,
                ).joinToString("\n"),
            connection = state.statusUi(),
            testing = state.connecting,
            error = state.status.takeIf { it.startsWith("error:") } ?: state.operationError,
        ),
        SetupActions(
            onEndpointChange = { endpoint = it },
            onUsernameChange = { username = it },
            onModeChange = { mode = it },
            onTokenChange = { token = it },
            onPasswordChange = { password = it },
            onTestConnection = { controller.connect(endpoint, password, token, username, mode == AuthModeUi.Password) },
            // Setup's Reconnect must honour the address on screen: wiring it to controller::reconnect
            // re-ran the SAVED profile, so an edited Server silently reverted to the old endpoint.
            onReconnect = { controller.connect(endpoint, password, token, username, mode == AuthModeUi.Password) },
            onBack = back,
        ),
    )
}
