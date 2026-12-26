package app.lectrice.feature.reader

import android.app.KeyguardManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import app.lectrice.core.designsystem.Banner
import app.lectrice.core.designsystem.BannerAction
import app.lectrice.core.designsystem.BannerKind
import app.lectrice.core.designsystem.BesideOrStacked
import app.lectrice.core.designsystem.CoversScreen
import app.lectrice.core.designsystem.HintTooltip
import app.lectrice.core.designsystem.LectriceIcon
import app.lectrice.core.designsystem.LectriceIconButton
import app.lectrice.core.designsystem.LectriceIcons
import app.lectrice.core.designsystem.LectriceMenu
import app.lectrice.core.designsystem.LectriceSnackbar
import app.lectrice.core.designsystem.LectriceTextButton
import app.lectrice.core.designsystem.LectriceTheme
import app.lectrice.core.designsystem.LinearProgress
import app.lectrice.core.designsystem.ListenButton
import app.lectrice.core.designsystem.LocalReducedMotion
import app.lectrice.core.designsystem.MenuEntry
import app.lectrice.core.designsystem.MessagesStandHere
import app.lectrice.core.designsystem.PillSizes
import app.lectrice.core.designsystem.ProgressLine
import app.lectrice.core.designsystem.Spinner
import app.lectrice.core.designsystem.StatusBarScrim
import app.lectrice.core.designsystem.Text
import app.lectrice.core.designsystem.UsesScreen
import app.lectrice.core.designsystem.canSayOwnMessage
import app.lectrice.core.designsystem.motionSpring
import app.lectrice.core.model.BookmarkState
import app.lectrice.core.model.PageView
import app.lectrice.core.model.Pages
import app.lectrice.core.model.PlaybackSpeed
import app.lectrice.core.model.PlaybackStatus
import app.lectrice.core.model.PrepareScope
import app.lectrice.core.model.SleepTimer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private enum class ChipDirection { Up, Down }

/**
 * The reader (files 04–07, 15, 16): text, pill, banners, sheets, the Listen view and the pushed export page. Business
 * state is [state]; which sheet is open, follow-scroll, the collapsed pill and the Listen view are screen state.
 */
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    actions: ReaderActions,
    onBack: () -> Unit,
    /** The setting: only then can the window show over the lock screen, so only then are the lock marks drawn. */
    listenOverLockScreen: Boolean,
    /** Only what a locked phone may offer is on the screen, or no longer: the window may show over the lock screen only then. */
    onOnlyListening: (Boolean) -> Unit,
    exportPage: @Composable (onBack: () -> Unit) -> Unit,
    /** File 23 B2/B4: "Use another file…" / "Find it again…"; the host opens the audio picker. */
    onPickAudiobook: () -> Unit = {},
    /** The app's frame draws the small player over this screen. A book that is only shown ([Stand.OnlyShown]) has no pill of its own then. */
    isPlayerBelow: Boolean = false,
) {
    val c = LectriceTheme.colors
    val reduced = LocalReducedMotion.current
    val density = LocalDensity.current
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()

    val ui = rememberReaderScreenState()
    val scrubber = remember(density) { ScrubberState(density) }
    val listState = rememberLazyListState()
    val layouts = remember { ReaderLayouts() }
    val pictures = remember(actions) { FigurePictures({ actions.figureBytes(it) }) }
    DisposableEffect(context, pictures) {
        val app = context.applicationContext
        // Any trim call (low memory, or the app is no longer on screen) empties the cache: it is rebuilt from the files.
        val callbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) = pictures.clear()
            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = pictures.clear()
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        app.registerComponentCallbacks(callbacks)
        onDispose {
            app.unregisterComponentCallbacks(callbacks)
            pictures.clear()
        }
    }

    val player = state.player
    val playing = player?.isPlaying == true
    val playingNow = rememberUpdatedState(playing)
    val content = state.content
    val ready = content as? ReaderContent.Ready
    val currentSentence = rememberUpdatedState(state.currentSentenceId)
    val currentBlock = rememberUpdatedState(state.currentBlockIndex)
    val marks = rememberUpdatedState(state.marks)
    val heldSentence = remember { derivedStateOf { ui.held?.sentenceId } }
    val textHandlers = remember(actions) {
        ReaderTextHandlers(
            onTapSentence = { ui.follow = true; actions.jumpToSentence(it) },
            onTapBlock = { ui.follow = true; actions.tapBlock(it) },
            onHoldSentence = { sentenceId, at -> ui.held = HeldSentence(sentenceId, at) },
            onPlayFrom = { ui.follow = true; actions.playFrom(it) },
            onBookmark = { actions.pressBookmark(it) },
            onNote = { actions.openNote(it) },
            onRemoveBookmark = { actions.removeBookmark(it) },
            onOpenFigure = { ui.openFigure = it },
            onSeePage = ui::seePage,
        )
    }
    val band = if (density.fontScale >= TALL_FONT_SCALE) BAND_TALL else BAND
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }

    val overLockScreen = rememberUpdatedState(listenOverLockScreen)
    fun keyguardUp() = overLockScreen.value && keyguard?.isKeyguardLocked == true

    fun whenUnlocked(action: () -> Unit) {
        val host = activity
        ui.locked = keyguardUp()
        if (!ui.locked || host == null || keyguard == null) return action()
        keyguard.requestDismissKeyguard(host, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                ui.locked = false
                action()
            }
        })
    }

    val scrollConnection = remember {
        object : NestedScrollConnection {
            private var accumulated = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                ui.follow = false
                ui.lastTouchMs = System.currentTimeMillis()
                accumulated = if ((accumulated < 0) != (available.y < 0)) available.y else accumulated + available.y
                val threshold = with(density) { COLLAPSE_SCROLL.toPx() }
                if (accumulated <= -threshold && playingNow.value && ui.sheet == ReaderSheet.None) ui.collapsed = true
                if (accumulated >= threshold) ui.collapsed = false
                return Offset.Zero
            }
        }
    }

    // Keyguard (file 06 §3.6): checked when the screen comes back and when the Listen view opens.
    LifecycleResumeEffect(keyguard) {
        ui.locked = keyguardUp()
        onPauseOrDispose { }
    }
    LaunchedEffect(ui.listenOpen, listenOverLockScreen) { if (ui.listenOpen) ui.locked = keyguardUp() }
    DisposableEffect(context, keyguard) {
        val stop = watchKeyguard(context) { unlocked -> ui.locked = !unlocked && keyguardUp() }
        onDispose { stop() }
    }
    val onlyListening = state.showsOnlyListening(ui)
    val onlyListeningChanged = rememberUpdatedState(onOnlyListening)
    DisposableEffect(onlyListening) {
        onlyListeningChanged.value(onlyListening)
        onDispose { }
    }

    // Pill collapse: 4 s without touching while playing (file 05 §3.3); pausing always expands.
    LaunchedEffect(playing, ui.sheet, ui.listenOpen, ui.lastTouchMs, ui.collapsed) {
        if (!playing) {
            ui.collapsed = false
            return@LaunchedEffect
        }
        if (ui.collapsed || ui.sheet != ReaderSheet.None || ui.listenOpen) return@LaunchedEffect
        delay(IDLE_COLLAPSE_MS)
        ui.collapsed = true
    }

    LaunchedEffect(state.stand) { if (state.stand == Stand.OnlyShown) ui.dropVoice() }

    val keeper = remember { LineKeeper(listState, layouts) }
    val textSize = rememberUpdatedState(state.textSize)
    val pinch = remember(actions) { PinchSize({ textSize.value }, actions::setTextSize, keeper::lineAt) }

    // Follow-scroll (file 04 §3.4). As long as nothing is read here, the view goes once to where the book was left.
    var isPlaced by remember { mutableStateOf(false) }
    var initialDone by remember { mutableStateOf(false) }
    val follow by rememberUpdatedState<suspend (isResized: Boolean) -> Unit> { isResized ->
        val place = state.currentPlace ?: state.startAt.takeIf { !isPlaced || isResized }
        if (place != null && ready != null && ui.follow && listState.layoutInfo.viewportSize.height > 0) {
            scrollToSentence(listState, layouts, place, band, animate = initialDone && !reduced && !isResized, force = !initialDone)
            isPlaced = true
            // Until then the player can still say another sentence, and that one has its place at once, too.
            initialDone = state.stand != Stand.Undecided
        }
    }
    LaunchedEffect(state.currentPlace, state.followRequest, ui.follow, ready != null) {
        // The page doesn't move under two fingers. The line between them stays until the sentence after this one.
        if (pinch.line == null) follow(false)
    }
    // The first layout, and each one after the window or Android's own letters got another size, is put in its place before it is drawn.
    // The lines stay where they are when the look of the page changes: [rememberShownShape].
    val windowDensity = rememberUpdatedState(density)
    var laidOutFor by remember { mutableStateOf<Pair<IntSize, Density>?>(null) }
    val onLaidOut: suspend (TextShape) -> Unit = remember(keeper) {
        { shape ->
            keeper.laidOut(shape)
            val window = listState.layoutInfo.viewportSize to windowDensity.value
            if (window != laidOutFor) {
                laidOutFor = window
                follow(true)
            }
        }
    }
    OnRequest(state.followRequest) { ui.follow = true }
    OnRequest(state.bannerRequest) { ui.bannerHidden = false }
    // A place that isn't read aloud: it is shown, and the view stays there.
    LaunchedEffect(state.lookAt, ready != null) {
        val place = state.lookAt ?: return@LaunchedEffect
        if (ready == null) return@LaunchedEffect
        ui.follow = false
        scrollTo(listState, place.blockIndex, band, animate = !reduced, force = true) { layouts.placeTop(place.blockIndex, place.sentenceId) }
        actions.looked()
    }
    val chipDirection by remember {
        derivedStateOf { if (ui.follow) null else sentencePosition(listState, layouts, currentBlock.value, currentSentence.value, band) }
    }
    LaunchedEffect(listState) {
        snapshotFlow { chipDirection }.collect {
            // Gone because the sentence is in view again, and not because another book is heard.
            if (it == null && currentSentence.value != null && !ui.follow && listState.layoutInfo.totalItemsCount > 0) ui.follow = true
        }
    }

    // Kept: a new one with every sentence would compose the text anew each time.
    val pinchable = remember(pinch) { Modifier.pinchSize(pinch) }
    val shape = rememberShownShape(
        TextShape(state.textSize, state.look),
        keeper,
        line = { pinch.line ?: keeper.sentence(state.currentBlockIndex, state.currentSentenceId).takeIf { ui.follow } ?: keeper.lineAt(listState.layoutInfo.viewportSize.height * band.target) },
        onShown = pinch::shown,
    )
    KeepScreenOn(ReadingAlong(state.isScreenKeptOn, isHeard = playing && !player.isInterrupted, follows = ui.follow, isListenOpen = ui.listenOpen, isLocked = ui.locked))

    // The Back button can only be used where it is seen.
    val back = state.back
    val backHeld = ui.sheet != ReaderSheet.None || ui.isViewerOpen || (back?.isOffered == true && ui.backFocused)
    LaunchedEffect(backHeld) { actions.holdBackOffer(backHeld) }
    val goBack: () -> Unit = {
        ui.follow = true
        actions.goBack()
    }

    KeepNote(actions)
    NoteOutOfSight(actions)
    val canSayOwn = canSayOwnMessage(state.message != null || state.bookmarkMessage != null)
    // What is drawn. A message of its own that has to wait comes afterwards.
    val shown = if (canSayOwn) state else state.copy(message = null, bookmarkMessage = null)
    HoldBookmarkMessage(state.bookmarkMessage, isCovered = !canSayOwn || ui.isViewerOpen || state.note != null || ui.messageFocused, actions::holdBookmarkMessage)

    // Snackbar messages (shown 4 s). Over an open note they would cover its buttons, so they wait for it.
    LaunchedEffect(shown.message, state.note == null) {
        if (shown.message != null && state.note == null) {
            delay(SNACK_MS)
            actions.messageShown()
        }
    }
    LaunchedEffect(state.banner) {
        if (state.banner == null) ui.bannerHidden = false
        if (state.banner !is ReaderBanner.SlowPhone) ui.tipHeight = 0.dp
    }

    val noVoice = state.voiceMissing || player?.status == PlaybackStatus.VoiceMissing
    val voiceFailed = player?.status == PlaybackStatus.VoiceFailed
    val statusTap: () -> Unit = {
        when {
            noVoice -> actions.openModelSetup()
            voiceFailed || state.banner == ReaderBanner.AudiobookMissing -> ui.bannerHidden = false
            else -> {
                actions.pillHintDone()
                ui.openListen()
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(c.bg)
            .onGloballyPositioned { ui.origin = it.positionInRoot() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    ui.lastTouchMs = System.currentTimeMillis()
                }
            },
    ) {
        val screenWidth = maxWidth
        val status = rememberPillStatus(player, state.voiceMissing, screenWidth, state.helper)
        val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val cutout = WindowInsets.displayCutout.asPaddingValues()
        val layoutDirection = LocalLayoutDirection.current
        // The pill, or "Listen to …", which leaves the pill's place to the small player.
        val isOnlyShown = state.stand == Stand.OnlyShown
        val barBottom = navInset + if (isOnlyShown && isPlayerBelow) PillSizes.bottomRoom() else PillSizes.BOTTOM
        val aboveBar = barBottom + (if (isOnlyShown) ui.listenButtonHeight else PillSizes.height()) + 12.dp

        // Everything the open Listen view or a viewer covers stays out of the accessibility tree.
        val covered = (state.listen != null && ui.listenFullyOpen) || ui.isViewerOpen || state.note != null
        Box(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics { } else Modifier)) {
            when (content) {
                ReaderContent.Loading -> LoadingView()
                ReaderContent.Recleaning -> RecleaningView(onCancel = onBack)
                is ReaderContent.Failed -> FailedView(onBack)
                is ReaderContent.Ready -> ReaderText(
                    blocks = content.blocks,
                    shape = shape,
                    quietOthers = state.look.quietOthers,
                    readSkipped = state.readAloud.skippedBlocks,
                    currentSentence = currentSentence,
                    currentBlock = currentBlock,
                    listState = listState,
                    layouts = layouts,
                    contentPadding = PaddingValues(
                        start = cutout.calculateStartPadding(layoutDirection),
                        top = statusInset + 24.dp,
                        end = cutout.calculateEndPadding(layoutDirection),
                        bottom = aboveBar + 36.dp + ui.tipHeight,
                    ),
                    scrollConnection = scrollConnection,
                    handlers = textHandlers,
                    marks = marks,
                    held = heldSentence,
                    foldedQuery = state.find.foldedQuery,
                    pictures = pictures,
                    onLaidOut = onLaidOut,
                    modifier = pinchable,
                )
            }
            // Opaque behind the status bar, then a short fade, so the text never meets the clock.
            Column(Modifier.fillMaxWidth()) {
                StatusBarScrim()
                Box(Modifier.fillMaxWidth().height(STATUS_FADE).background(Brush.verticalGradient(listOf(c.bg, c.bg.copy(alpha = 0f)))))
            }

            PinchLabel(pinch, Modifier.align(Alignment.Center))

            ReaderBanners(shown, actions, ui, aboveBar, chipDirection, goBack) {
                ui.follow = true
                scope.launch {
                    val place = state.currentPlace ?: return@launch
                    scrollToSentence(listState, layouts, place, band, animate = !reduced, force = true)
                }
            }

            if (isOnlyShown) {
                if (ready != null) ListenBar(ready.title, state, actions, ui, Modifier.align(Alignment.BottomCenter).padding(bottom = barBottom))
            } else {
                if (ui.collapsed) ProgressLine(player?.bookPercent?.div(PERCENT) ?: 0f, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
                Pill(
                    player = player,
                    status = status,
                    enabled = ready != null && player != null,
                    playsWhenLoaded = state.playsWhenLoaded,
                    collapsed = ui.collapsed,
                    screenWidth = screenWidth,
                    scrubber = scrubber,
                    onPlayPause = actions::playPause,
                    onPrevious = actions::previous,
                    onNext = actions::next,
                    onStatusTap = statusTap,
                    onMore = { ui.sheet = ReaderSheet.Player },
                    onChapters = { ui.sheet = ReaderSheet.Chapters },
                    onDragUp = { ui.sheet = ReaderSheet.Player },
                    onExpand = { ui.collapsed = false },
                    onSetSpeed = actions::setSpeed,
                    back = back,
                    onGoBack = goBack,
                    onGestureUsed = actions::pillHintDone,
                    onBounds = { pill, _ -> ui.pillBounds = pill },
                    modifier = Modifier.align(Alignment.BottomStart).padding(bottom = barBottom),
                    playModifier = focusAfterListenButton(ui),
                )
            }
        }

        // Said once for each jump, whichever view shows the button. It is always there: only a change is spoken.
        val offer = back?.takeIf { it.isOffered }?.let { stringResource(R.string.reader_back_offer_a11y, it.pageLabel) }.orEmpty()
        Spoken(offer)
        BookmarkSpoken(state.notice, actions::noticeSpoken)

        Box(Modifier.fillMaxSize().then(if (state.note != null) Modifier.clearAndSetSemantics { } else Modifier)) {
            ListenLayer(shown, actions, ui, scrubber, ::whenUnlocked)
            ReaderSheets(state, actions, ui, scrubber, onPickAudiobook, goBack, exportPage)
        }
        FigureLayer(ready?.blocks, ui, pictures)
        PageLayer(ready, state.page, actions, ui)
        // Over whatever covers the text, else they stand above the pill.
        if (state.note == null && (ui.sheet != ReaderSheet.None || ui.listenOpen)) {
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding().padding(LectriceTheme.space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LectriceTheme.space.s),
            ) {
                if (ui.sheet != ReaderSheet.None) shown.bookmarkMessage?.let { BookmarkMessageBar(it, rememberBookmarkMessageHandlers(shown, actions, ui, ::whenUnlocked), { focused -> ui.messageFocused = focused }) }
                MessageSnackbar(shown.message, Modifier)
            }
        }
        ui.held?.let { held -> SentenceMenu(held, state.marks, textHandlers) { ui.held = null } }
        // Nothing of a note is drawn over the lock screen, not even for the moment until the window is behind it.
        state.note?.takeIf { ready != null && !ui.locked }?.let { NoteSheet(it, actions) }

        if (scrubber.open) {
            CoversScreen()
            BackHandler { scrubber.close() }
            Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { scrubber.close() })
            SpeedScrubberOverlay(scrubber, origin = ui.origin)
        }
    }
}

private val ReaderUiState.currentPlace: LookAt? get() = currentBlockIndex?.let { block -> currentSentenceId?.let { LookAt(block, it) } }

/** Each time [request] goes up, once: not again when the reader comes back from another screen. */
@Composable
private fun OnRequest(request: Int, onAsked: () -> Unit) {
    var seen by rememberSaveable { mutableIntStateOf(request) }
    LaunchedEffect(request) {
        if (request > seen) onAsked()
        seen = request
    }
}

/** The bottom of a book that is only shown. */
@Composable
private fun ListenBar(title: String, state: ReaderUiState, actions: ReaderActions, ui: ReaderScreenState, modifier: Modifier) {
    val density = LocalDensity.current
    // Not yet, or taken back.
    LaunchedEffect(state.playsWhenLoaded) { if (!state.playsWhenLoaded) ui.isListenPressed = false }
    ListenButton(
        title,
        isOnItsWay = state.playsWhenLoaded,
        onListen = {
            ui.isListenPressed = true
            actions.listen()
        },
        // One button for both, so it leads back to the words that were looked for.
        onChapters = { ui.sheet = if (state.find.query.isEmpty()) ReaderSheet.Chapters else ReaderSheet.Find },
        modifier.onSizeChanged { ui.listenButtonHeight = with(density) { it.height.toDp() } },
    )
}

/** For the pill's ⏯: whoever pressed "Listen to …", which is gone now, goes on there. TalkBack would begin at the top of the page. */
@Composable
private fun focusAfterListenButton(ui: ReaderScreenState): Modifier {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (ui.isListenPressed) runCatching { focus.requestFocus() }
        ui.isListenPressed = false
    }
    return remember(context) {
        val accessibility = context.getSystemService(AccessibilityManager::class.java)
        // A button that is pressed with a finger doesn't take the focus, and TalkBack counts as one.
        Modifier.focusRequester(focus).focusProperties { if (accessibility?.isTouchExplorationEnabled == true) canFocus = true }
    }
}

/** What floats over the text: the voice-failed banner, the slow-phone tip, the two ways back, the snackbar and the pill hint. */
@Composable
private fun BoxScope.ReaderBanners(state: ReaderUiState, actions: ReaderActions, ui: ReaderScreenState, aboveBar: Dp, chipDirection: ChipDirection?, onGoBack: () -> Unit, onBackToCurrent: () -> Unit) {
    val density = LocalDensity.current
    val context = LocalContext.current
    val playing = state.player?.isPlaying == true
    val touchExploration = remember(context) { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }

    state.banner?.let { banner ->
        when (banner) {
            is ReaderBanner.VoiceFailed -> ProblemBanner(banner.text, R.string.reader_try_again, actions::bannerAction, ui)
            ReaderBanner.AudiobookMissing -> ProblemBanner(R.string.banner_audiobook_missing, R.string.audiobook_use_phone_voice, actions::bannerAction, ui)
            is ReaderBanner.SlowPhone -> SlowPhoneTip(
                banner,
                actions,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = aboveBar)
                    .onSizeChanged { ui.tipHeight = with(density) { it.height.toDp() } },
            )
        }
    }

    // Above the tip, and above each other where they don't fit side by side.
    val aboveTip = aboveBar + if (ui.tipHeight > 0.dp) ui.tipHeight + 8.dp else 0.dp
    var chipsHeight by remember { mutableStateOf(0.dp) }
    BesideOrStacked(
        start = { state.back?.takeIf { it.isOffered }?.let { BackToPageChip(it.pageLabel, Modifier, onFocused = { focused -> ui.backFocused = focused }, onGoBack) } },
        end = { chipDirection?.let { BackToCurrentChip(it, onBackToCurrent) } },
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = aboveTip).onSizeChanged { chipsHeight = with(density) { it.height.toDp() } },
        gap = 8.dp,
    )

    val messagePlace = Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = aboveTip + chipsHeight + if (chipsHeight > 0.dp) 8.dp else 0.dp)
    MessagesStandHere(messagePlace)
    if (state.note == null && ui.sheet == ReaderSheet.None && !ui.listenOpen) {
        Column(
            messagePlace,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.bookmarkMessage?.let { BookmarkMessageBar(it, BookmarkMessageHandlers(actions::addNote, actions::undoBookmark), { focused -> ui.messageFocused = focused }) }
            MessageSnackbar(state.message, Modifier)
        }
    }

    LaunchedEffect(playing, ui.collapsed, state.pillHintSeen, ui.sheet, ui.listenOpen) {
        ui.hintShown = false
        if (state.pillHintSeen || touchExploration || !playing || ui.collapsed || ui.sheet != ReaderSheet.None || ui.listenOpen) return@LaunchedEffect
        delay(HINT_DELAY_MS)
        ui.hintShown = true
    }
    if (ui.hintShown) {
        HintTooltip(stringResource(R.string.pill_hint), stringResource(R.string.hint_got_it), actions::pillHintDone, Modifier.align(Alignment.BottomCenter).padding(start = 16.dp, end = 16.dp, bottom = aboveBar))
    }
}

/** Nothing plays, why, and what helps. Once closed, it comes back when the pill's text is pressed. */
@Composable
private fun BoxScope.ProblemBanner(@StringRes text: Int, @StringRes action: Int, onAction: () -> Unit, ui: ReaderScreenState) {
    if (ui.bannerHidden) return
    Banner(BannerKind.Err, LectriceIcons.Error, stringResource(text), Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        BannerAction(stringResource(action), BannerKind.Err, onAction)
        LectriceIconButton(LectriceIcons.Close, stringResource(R.string.banner_dismiss), { ui.bannerHidden = true }, tint = LectriceTheme.colors.errFg, size = 40.dp)
    }
}

@Composable
private fun MessageSnackbar(message: ReaderMessage?, modifier: Modifier) {
    val text = when (message) {
        null -> return
        ReaderMessage.PrepareQueued -> stringResource(R.string.reader_snack_prepare_queued)
        ReaderMessage.BookGone -> stringResource(R.string.reader_snack_book_gone)
        ReaderMessage.AudiobookMissing -> stringResource(R.string.reader_snack_audiobook_missing)
        ReaderMessage.BookDamaged -> stringResource(R.string.reader_snack_book_damaged)
        is ReaderMessage.AudiobookFailed -> stringResource(message.name.audiobookMessage())
        is ReaderMessage.BookmarkFailed -> stringResource(message.name.bookmarkMessage())
        ReaderMessage.BookmarksNotLoaded -> stringResource(R.string.bookmark_error_not_loaded)
    }
    LectriceSnackbar(text, modifier)
}

/** Always there and seen by nobody: only a change of [text] is spoken. */
@Composable
private fun Spoken(text: String) = Box(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })

@Composable
private fun BookmarkSpoken(notice: BookmarkNotice?, onSpoken: () -> Unit) {
    Spoken(notice?.text().orEmpty())
    // Empty again, so the same words are a change the next time.
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        delay(SPOKEN_MS)
        onSpoken()
    }
}

/** "F8 C": holding a sentence. */
@Composable
private fun SentenceMenu(held: HeldSentence, marks: Map<Int, Map<Int, BookmarkState>>, handlers: ReaderTextHandlers, onDismiss: () -> Unit) {
    val state = marks.values.firstNotNullOfOrNull { it[held.sentenceId] } ?: BookmarkState.Empty
    val bookmark = if (state == BookmarkState.Empty) {
        listOf(MenuEntry(stringResource(R.string.bookmark_add), state.icon()) { handlers.onBookmark(held.sentenceId) })
    } else {
        listOf(
            MenuEntry(stringResource(R.string.note_open), LectriceIcons.BookmarkNote) { handlers.onNote(held.sentenceId) },
            MenuEntry(stringResource(R.string.bookmark_remove), LectriceIcons.Delete) { handlers.onRemoveBookmark(held.sentenceId) },
        )
    }
    val play = MenuEntry(stringResource(R.string.reader_play_from_here), LectriceIcons.PlayArrow) { handlers.onPlayFrom(held.sentenceId) }
    LectriceMenu(bookmark + play, onDismiss, at = held.at.round())
}

/** An open note comes back after the process was ended, with what was typed. */
@Composable
private fun KeepNote(actions: NoteActions) {
    val restored = rememberSaveable(saver = keptNoteSaver(actions)) { mutableStateOf(null) }
    LaunchedEffect(Unit) { restored.value?.let(actions::restoreNote) }
}

/** Asked at the moment of saving, so that typing doesn't have to go through the screen's state. */
private fun keptNoteSaver(actions: NoteActions) = Saver<State<NoteDraft?>, ArrayList<Any?>>(
    save = { actions.keptNote()?.let { arrayListOf(it.sentenceId, it.isWriting, it.text, it.before) } },
    restore = { (sentenceId, isWriting, text, before) -> mutableStateOf(NoteDraft(sentenceId as Int, isWriting as Boolean, text as String, before as String?)) },
)

/** Another app is in front, or the phone is locked: nobody knows whether this one comes back. */
@Composable
private fun NoteOutOfSight(actions: NoteActions) {
    val activity = LocalActivity.current
    LifecycleStartEffect(actions) {
        actions.noteInSight()
        onStopOrDispose { if (activity?.isChangingConfigurations != true) actions.noteOutOfSight() }
    }
}

/** In the Listen view and in its sheets, which can be over the lock screen. */
@Composable
private fun rememberBookmarkMessageHandlers(state: ReaderUiState, actions: ReaderActions, ui: ReaderScreenState, whenUnlocked: (action: () -> Unit) -> Unit): BookmarkMessageHandlers {
    val message = rememberUpdatedState(state.bookmarkMessage)
    return remember(ui, actions) {
        val guard = ListeningGuard(ui, whenUnlocked)
        BookmarkMessageHandlers(onAddNote = { guard.addNote(actions::addNote) }, onUndo = { guard.undoBookmark(message.value, actions::undoBookmark) })
    }
}

@Composable
private fun ListenLayer(state: ReaderUiState, actions: ReaderActions, ui: ReaderScreenState, scrubber: ScrubberState, whenUnlocked: (action: () -> Unit) -> Unit) {
    if (!ui.listenOpen || state.listen == null) return
    UsesScreen()
    val bookmarkMessage = rememberBookmarkMessageHandlers(state, actions, ui, whenUnlocked)
    ListenView(
        state = state,
        actions = actions,
        scrubber = scrubber,
        openProgress = ui.listenProgress.value,
        pillBounds = ui.pillBounds,
        origin = ui.origin,
        locked = ui.locked,
        isCovered = ui.sheet != ReaderSheet.None || state.note != null,
        backEnabled = ui.sheet == ReaderSheet.None && state.note == null && !scrubber.open,
        handlers = remember(ui, actions, bookmarkMessage) {
            val guard = ListeningGuard(ui, whenUnlocked)
            ListenHandlers(
                onClose = guard::close,
                onBookmark = { sentenceId, bookmark -> guard.pressBookmark(bookmark) { actions.pressBookmark(sentenceId) } },
                bookmarkMessage = bookmarkMessage,
                onMessageFocused = { ui.messageFocused = it },
                onOpenSheet = guard::open,
                onHintDone = actions::listenHintDone,
                onBackFocused = { ui.backFocused = it },
            )
        },
    )
}

/** The figure viewer over everything else. The open figure is kept by block id, so it comes back after a rotation. */
@Composable
private fun FigureLayer(blocks: List<ReaderBlock>?, ui: ReaderScreenState, pictures: FigurePictures) {
    val blockId = ui.openFigure ?: return
    if (blocks == null) return
    val figure = remember(blocks, blockId) { blocks.firstOrNull { it.id == blockId }?.figure }
    val image = FigureMath.drawable(figure?.image)
    if (figure == null || image == null) {
        LaunchedEffect(blockId) { ui.openFigure = null }
        return
    }
    FigureViewer(figure, image, pictures, onSeePage = { ui.seePage(figure.pdfPage) }, onClose = { ui.openFigure = null })
}

@Composable
private fun PageLayer(ready: ReaderContent.Ready?, view: PageView?, actions: PageActions, ui: ReaderScreenState) {
    val pageIndex = ui.openPage ?: return
    if (ready == null) return
    PageViewer(pageIndex, ready.pageCount, Pages.printedLabel(ready.pageLabels, pageIndex), view, actions, onTurn = { ui.openPage = it }, onClose = { ui.openPage = null })
}

@Composable
private fun ReaderSheets(state: ReaderUiState, actions: ReaderActions, ui: ReaderScreenState, scrubber: ScrubberState, onPickAudiobook: () -> Unit, onGoBack: () -> Unit, exportPage: @Composable (onBack: () -> Unit) -> Unit) {
    val player = state.player
    when (ui.sheet) {
        ReaderSheet.None -> Unit
        ReaderSheet.Player -> {
            BackHandler(enabled = !ui.exportOpen) { ui.closeSheet() }
            PlayerSheet(
                state = state,
                actions = actions,
                scrubber = scrubber,
                exportOpen = ui.exportOpen,
                onOpenExport = { ui.exportOpen = true },
                onCloseExport = { ui.exportOpen = false },
                places = PlaceHandlers(onChapters = { ui.sheet = ReaderSheet.Chapters }, onFind = { ui.sheet = ReaderSheet.Find }, onSeePage = { state.currentPage?.let(ui::seePage) }, onLook = { ui.sheet = ReaderSheet.Look }),
                onAudioSource = { ui.exportOpen = false; ui.sheet = ReaderSheet.AudioSource },
                onLibrary = { ui.closeSheet(); ui.dropListen(); actions.openLibrary() },
                onDismiss = ui::closeSheet,
                exportPage = exportPage,
            )
        }
        ReaderSheet.Chapters, ReaderSheet.Find -> {
            BackHandler { ui.sheet = ReaderSheet.None }
            ChaptersSheet(
                state,
                actions,
                startsInField = ui.sheet == ReaderSheet.Find,
                ChaptersHandlers(
                    onPickChapter = { sentenceId -> ui.follow = true; actions.goToChapter(sentenceId); ui.sheet = ReaderSheet.None },
                    onPickBookmark = { sentenceId -> actions.goToPlace(sentenceId); ui.sheet = ReaderSheet.None },
                    // The text is what shows it.
                    onPickPlace = { sentenceId -> ui.closeListen(); actions.lookAtPlace(sentenceId); ui.sheet = ReaderSheet.None },
                    onNote = actions::openNote,
                    onBack = { onGoBack(); ui.sheet = ReaderSheet.None },
                    onDismiss = { ui.sheet = ReaderSheet.None },
                ),
            )
        }
        ReaderSheet.Look -> {
            BackHandler { ui.sheet = ReaderSheet.None }
            PageLookSheet(state, actions, onDismiss = { ui.sheet = ReaderSheet.None })
        }
        ReaderSheet.Speed -> {
            BackHandler { ui.sheet = ReaderSheet.None }
            ListenSpeedSheet(player?.speed ?: PlaybackSpeed.X1, onChange = actions::setSpeed, onDismiss = { ui.sheet = ReaderSheet.None })
        }
        ReaderSheet.Sleep -> {
            BackHandler { ui.sheet = ReaderSheet.None }
            ListenSleepSheet(player?.sleep ?: SleepTimer.Off, player?.hasToc == true, onPick = { actions.setSleep(it); ui.sheet = ReaderSheet.None }, onDismiss = { ui.sheet = ReaderSheet.None })
        }
        ReaderSheet.AudioSource -> {
            val audiobook = player?.audiobook
            BackHandler { ui.sheet = ReaderSheet.None }
            LaunchedEffect(audiobook == null) { if (audiobook == null) ui.sheet = ReaderSheet.None }
            if (audiobook != null) {
                AudioSourceSheet(
                    audiobook = audiobook,
                    onSelect = { actions.setAudioSource(it); ui.sheet = ReaderSheet.None },
                    onPickAudiobook = onPickAudiobook,
                    onRemoveLink = { actions.removeAudiobookLink(); ui.sheet = ReaderSheet.None },
                    onDismiss = { ui.sheet = ReaderSheet.None },
                )
            }
        }
    }
}

@Composable
private fun LoadingView() {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SPINNER_DELAY_MS)
        show = true
    }
    if (show) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
}

/** Leaving the screen, with the button or the back gesture, ends the update: the book stays as it was. */
@Composable
private fun RecleaningView(onCancel: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.reader_recleaning), style = LectriceTheme.type.body, color = LectriceTheme.colors.fg2, textAlign = TextAlign.Center)
            Text(stringResource(R.string.reader_recleaning_why), style = LectriceTheme.type.bodyS, color = LectriceTheme.colors.fg2, textAlign = TextAlign.Center)
        }
        LinearProgress(null)
        LectriceTextButton(stringResource(R.string.reader_recleaning_cancel), onCancel)
    }
}

@Composable
private fun FailedView(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
        Text(stringResource(R.string.reader_failed), style = LectriceTheme.type.body, color = LectriceTheme.colors.errFg)
        LectriceTextButton(stringResource(R.string.reader_try_again), onBack)
    }
}

/** R7 (file 12 §3.3): the slow-phone tip above the pill, dismissible, with "Set {best}" and the optional Prepare button. */
@Composable
private fun SlowPhoneTip(banner: ReaderBanner.SlowPhone, actions: ReaderActions, modifier: Modifier) {
    val c = LectriceTheme.colors
    val smooth = banner.best?.let { best -> if (best > PlaybackSpeed.X1) stringResource(R.string.banner_slow_phone_or, best.label) else best.label }
    val text = stringResource(R.string.banner_slow_phone, banner.speed.label) + (smooth?.let { " " + stringResource(R.string.banner_slow_phone_smooth, it) } ?: "")
    Banner(BannerKind.Warn, LectriceIcons.Warning, text, modifier) {
        banner.best?.let { best -> BannerAction(stringResource(R.string.banner_set_speed, best.label), BannerKind.Warn, actions::bannerAction) }
        if (banner.canPrepare) BannerAction(stringResource(R.string.banner_prepare), BannerKind.Warn) { actions.prepare(PrepareScope.ThisChapter); actions.dismissBanner() }
        LectriceIconButton(LectriceIcons.Close, stringResource(R.string.reader_tip_close), actions::dismissBanner, tint = c.warnFg, iconSize = TIP_CLOSE_ICON)
    }
}

/** R2: right 16, 12 above the pill; ↓ or ↑. */
@Composable
private fun BackToCurrentChip(direction: ChipDirection, onClick: () -> Unit) {
    val icon = if (direction == ChipDirection.Down) LectriceIcons.ArrowDownward else LectriceIcons.ArrowUpward
    FloatingChip(icon, stringResource(R.string.reader_back_to_current), stringResource(R.string.reader_back_to_current_a11y), Modifier, onClick = onClick)
}

/** After a jump, for 10 seconds: left 16, as high as "Back to current"; also above the Listen view's buttons. */
@Composable
internal fun BackToPageChip(pageLabel: String, modifier: Modifier, onFocused: (Boolean) -> Unit, onClick: () -> Unit) {
    FloatingChip(
        LectriceIcons.Undo,
        stringResource(R.string.reader_back_to_page, pageLabel),
        stringResource(R.string.reader_back_to_page_a11y, pageLabel),
        modifier.onFocusChanged { onFocused(it.hasFocus) },
        LectriceTheme.colors.accent,
        onClick,
    )
}

/** 40 dp visible in a 48 dp target. */
@Composable
internal fun FloatingChip(icon: ImageVector, text: String, label: String, modifier: Modifier, tint: Color = LectriceTheme.colors.fg, onClick: () -> Unit) {
    val c = LectriceTheme.colors
    Box(modifier.height(48.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .height(40.dp)
                .clip(CircleShape)
                .background(c.bg2)
                .border(1.dp, c.line, CircleShape)
                .clickable(interactionSource = null, indication = ripple(), role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label }
                .padding(start = 12.dp, end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LectriceIcon(icon, null, tint = tint, size = 20.dp)
            Text(text, style = LectriceTheme.type.label, maxLines = 1)
        }
    }
}

/** The viewport band (fractions of its height) inside which the current sentence may sit without a scroll. */
private class Band(val low: Float, val high: Float, val target: Float)

/** Where the current sentence's line top is relative to the band: above (↑), below (↓) or inside (null). */
private fun sentencePosition(listState: LazyListState, layouts: ReaderLayouts, blockIndex: Int?, sentenceId: Int?, band: Band): ChipDirection? {
    if (blockIndex == null || sentenceId == null) return null
    val info = listState.layoutInfo
    val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
    if (viewport <= 0f) return null
    val item = info.visibleItemsInfo.firstOrNull { it.index == blockIndex }
    if (item == null) return if (blockIndex < (info.visibleItemsInfo.firstOrNull()?.index ?: 0)) ChipDirection.Up else ChipDirection.Down
    val top = item.offset + (layouts.sentenceTop(blockIndex, sentenceId) ?: 0)
    return when {
        top < viewport * band.low -> ChipDirection.Up
        top > viewport * band.high -> ChipDirection.Down
        else -> null
    }
}

/** Puts the sentence's first line at the band's target (35 %) when it is outside the band, or always when [force]. */
private suspend fun scrollToSentence(listState: LazyListState, layouts: ReaderLayouts, place: LookAt, band: Band, animate: Boolean, force: Boolean) =
    scrollTo(listState, place.blockIndex, band, animate, force) { layouts.sentenceTop(place.blockIndex, place.sentenceId) }

/** The same for any place in a block; [topInBlock] is asked once the block is laid out. */
private suspend fun scrollTo(listState: LazyListState, blockIndex: Int, band: Band, animate: Boolean, force: Boolean, topInBlock: () -> Int?) {
    val info = listState.layoutInfo
    val viewport = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
    if (viewport <= 0f) return
    var item = info.visibleItemsInfo.firstOrNull { it.index == blockIndex }
    if (item == null) {
        listState.scrollToItem(blockIndex, -(viewport * band.target).roundToInt())
        withTimeoutOrNull(LAYOUT_WAIT_MS) { snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.index == blockIndex } }.first { it } }
        item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == blockIndex } ?: return
    }
    val inBlock = topInBlock() ?: 0
    val top = item.offset + inBlock
    if (!force && top >= viewport * band.low && top <= viewport * band.high) return
    // Not by scrollBy, which can leave the new places to the next frame.
    if (animate) listState.animateScrollBy(top - viewport * band.target, motionSpring(false)) else listState.scrollToItem(blockIndex, (inBlock - viewport * band.target).roundToInt())
}

private val BAND = Band(0.2f, 0.6f, 0.35f)
private val BAND_TALL = Band(0.15f, 0.5f, 0.35f)
internal const val TALL_FONT_SCALE = 2f
private const val PERCENT = 100f
private const val IDLE_COLLAPSE_MS = 4_000L
private const val HINT_DELAY_MS = 3_000L
private const val SNACK_MS = 4_000L
private const val SPOKEN_MS = 2_000L
private const val SPINNER_DELAY_MS = 150L
private const val LAYOUT_WAIT_MS = 500L
private val COLLAPSE_SCROLL = 24.dp
private val STATUS_FADE = 12.dp
private val TIP_CLOSE_ICON = 20.dp
