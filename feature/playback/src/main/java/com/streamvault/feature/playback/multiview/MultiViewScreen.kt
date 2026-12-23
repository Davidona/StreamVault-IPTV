package com.streamvault.feature.playback.multiview

import com.streamvault.core.ui.design.requestFocusSafely
import com.streamvault.feature.playback.ui.localizedName
import com.streamvault.core.ui.layout.isPortraitLayout

import com.streamvault.core.ui.design.BrowseShapes
import android.view.View
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.compose.runtime.rememberCoroutineScope
import com.streamvault.feature.playback.R
import com.streamvault.player.ui.PlayerRenderView
import com.streamvault.core.ui.components.dialogs.PinEntryDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogActionButton
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.components.dialogs.premiumDialogFieldBackdrops
import com.streamvault.core.ui.components.inputFieldColors
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.AppColors
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.browse.FocusBorder
import com.streamvault.core.ui.design.browse.Primary
import com.streamvault.player.PlayerRenderSurfaceType
import com.streamvault.player.PlayerSurfaceResizeMode
import kotlinx.coroutines.launch
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton

@Composable
fun MultiViewScreen(
    onBack: () -> Unit,
    viewModel: MultiViewViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    val firstSlotFocusRequester = remember { FocusRequester() }
    val firstControlFocusRequester = remember { FocusRequester() }
    var showReplacementPicker by remember { mutableStateOf(false) }
    var showControls by rememberSaveable { mutableStateOf(false) }
    val occupiedSlots = remember(uiState.slots) { uiState.slots.filterNot { it.isEmpty } }
    val useCenteredCompactLayout = uiState.centerTwoSlotLayout && occupiedSlots.size in 1..2
    val visibleSlots = if (useCenteredCompactLayout) occupiedSlots else uiState.slots
    val firstVisibleSlotIndex = visibleSlots.firstOrNull()?.index ?: 0

    BackHandler(enabled = showReplacementPicker) {
        if (uiState.pickerState.selectedCategory != null) {
            viewModel.backToPickerCategories()
        } else {
            showReplacementPicker = false
            viewModel.resetPicker()
        }
    }
    BackHandler(enabled = showControls) { showControls = false }
    BackHandler(enabled = !showReplacementPicker && !showControls) { onBack() }

    // initSlots() is driven by the ON_START lifecycle observer below; do not call it here.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(100)
        // No-op on failure: focus request can fail during composition transitions.
        firstSlotFocusRequester.requestFocusSafely()
    }

    LaunchedEffect(showControls) {
        if (showControls) {
            kotlinx.coroutines.delay(60)
            // No-op on failure: focus handoff can fail during composition transitions.
            firstControlFocusRequester.requestFocusSafely()
        }
    }

    LaunchedEffect(useCenteredCompactLayout, firstVisibleSlotIndex, uiState.focusedSlotIndex) {
        if (useCenteredCompactLayout && visibleSlots.none { it.index == uiState.focusedSlotIndex }) {
            viewModel.setFocus(firstVisibleSlotIndex)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.releasePlayersForBackground()
        }
    }

    // Prevent screen from sleeping while watching multiview
    val multiViewWindow = LocalActivity.current?.window
    DisposableEffect(Unit) {
        multiViewWindow?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { multiViewWindow?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.initSlots()
                Lifecycle.Event.ON_STOP -> viewModel.releasePlayersForBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    if (com.streamvault.core.ui.layout.currentAppLayout().isPhone) {
        MultiViewScreenPhone(uiState = uiState, visibleSlots = visibleSlots, viewModel = viewModel, onBack = onBack)
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(firstSlotFocusRequester)
            .onKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_MENU,
                    KeyEvent.KEYCODE_INFO -> {
                        showControls = !showControls
                        true
                    }
                    KeyEvent.KEYCODE_BACK -> {
                        when {
                            showReplacementPicker -> {
                                showReplacementPicker = false
                                true
                            }
                            showControls -> {
                                showControls = false
                                true
                            }
                            else -> false
                        }
                    }
                    else -> false
                }
            }
    ) {
        if (showReplacementPicker) {
            ReplaceSlotDialog(
                pickerState = uiState.pickerState,
                parentalControlLevel = uiState.parentalControlLevel,
                onDismiss = {
                    showReplacementPicker = false
                    viewModel.resetPicker()
                },
                onSelectCategory = viewModel::selectPickerCategory,
                onBackToCategories = viewModel::backToPickerCategories,
                onUpdateSearch = viewModel::updatePickerSearch,
                onVerifyPin = viewModel::verifyPin,
                onUnlockCategory = viewModel::unlockPickerCategory,
                isChannelLocked = viewModel::isPickerChannelLocked,
                onUnlockChannel = viewModel::unlockPickerChannel,
                onReplace = { channel ->
                    viewModel.replaceFocusedSlot(channel)
                    showReplacementPicker = false
                    viewModel.resetPicker()
                }
            )
        }

        Column(modifier = Modifier.fillMaxSize()) {
            if (isPortraitLayout()) {
                PortraitMultiViewGrid(
                    slots = visibleSlots,
                    focusedSlotIndex = uiState.focusedSlotIndex,
                    showSelectionBorder = uiState.showSelectionBorder,
                    showControls = showControls,
                    firstSlotFocusRequester = firstSlotFocusRequester,
                    firstControlFocusRequester = firstControlFocusRequester,
                    onSlotClick = { showControls = !showControls },
                    onSlotFocused = viewModel::setFocus
                )
            } else if (useCenteredCompactLayout) {
                CenteredCompactLayout(
                    slots = visibleSlots,
                    focusedSlotIndex = uiState.focusedSlotIndex,
                    showSelectionBorder = uiState.showSelectionBorder,
                    showControls = showControls,
                    firstSlotFocusRequester = firstSlotFocusRequester,
                    firstControlFocusRequester = firstControlFocusRequester,
                    onSlotClick = { showControls = !showControls },
                    onSlotFocused = viewModel::setFocus
                )
            } else {
                StandardMultiViewGrid(
                    slots = uiState.slots,
                    focusedSlotIndex = uiState.focusedSlotIndex,
                    showSelectionBorder = uiState.showSelectionBorder,
                    showControls = showControls,
                    firstSlotFocusRequester = firstSlotFocusRequester,
                    firstControlFocusRequester = firstControlFocusRequester,
                    onSlotClick = { showControls = !showControls },
                    onSlotFocused = viewModel::setFocus
                )
            }
        }

        val focused = uiState.slots.getOrNull(uiState.focusedSlotIndex)
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(animationSpec = tween(180)),
            exit = fadeOut(animationSpec = tween(140)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.26f))
            ) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    EnhancedMultiViewControlHud(
                        focused = focused,
                        uiState = uiState,
                        firstControlFocusRequester = firstControlFocusRequester,
                        onShowReplacementPicker = {
                            viewModel.openReplacementPicker()
                            showReplacementPicker = true
                        },
                        onRemoveFocusedSlot = viewModel::removeFocusedSlot,
                        onRetryFocusedSlot = viewModel::retryFocusedSlot,
                        onClearPinnedAudio = viewModel::clearPinnedAudio,
                        onPinAudioToFocusedSlot = viewModel::pinAudioToFocusedSlot,
                        onLoadPreset = viewModel::loadPreset,
                        onSavePreset = viewModel::saveCurrentAsPreset
                    )
                }
            }
        }
    }
}

@Composable
private fun PortraitMultiViewGrid(
    slots: List<MultiViewSlot>,
    focusedSlotIndex: Int,
    showSelectionBorder: Boolean,
    showControls: Boolean,
    firstSlotFocusRequester: FocusRequester,
    firstControlFocusRequester: FocusRequester,
    onSlotClick: () -> Unit,
    onSlotFocused: (Int) -> Unit
) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        slots.forEachIndexed { index, slot ->
            GridPlayerCell(
                slot = slot,
                slotIndex = slot.index,
                focusedSlotIndex = focusedSlotIndex,
                showSelectionBorder = showSelectionBorder,
                showControls = showControls,
                onClick = onSlotClick,
                onFocused = onSlotFocused,
                firstSlotFocusRequester = firstSlotFocusRequester.takeIf { index == 0 },
                firstControlFocusRequester = firstControlFocusRequester,
                modifier = Modifier.fillMaxWidth().weight(1f)
            )
        }
    }
}

@Composable
private fun StandardMultiViewGrid(
    slots: List<MultiViewSlot>,
    focusedSlotIndex: Int,
    showSelectionBorder: Boolean,
    showControls: Boolean,
    firstSlotFocusRequester: FocusRequester,
    firstControlFocusRequester: FocusRequester,
    onSlotClick: () -> Unit,
    onSlotFocused: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.weight(1f)) {
            GridPlayerCell(
                slot = slots.getOrNull(0),
                slotIndex = 0,
                focusedSlotIndex = focusedSlotIndex,
                showSelectionBorder = showSelectionBorder,
                showControls = showControls,
                onClick = onSlotClick,
                onFocused = onSlotFocused,
                firstSlotFocusRequester = firstSlotFocusRequester,
                firstControlFocusRequester = firstControlFocusRequester,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            GridPlayerCell(
                slot = slots.getOrNull(1),
                slotIndex = 1,
                focusedSlotIndex = focusedSlotIndex,
                showSelectionBorder = showSelectionBorder,
                showControls = showControls,
                onClick = onSlotClick,
                onFocused = onSlotFocused,
                firstSlotFocusRequester = null,
                firstControlFocusRequester = firstControlFocusRequester,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
        Row(modifier = Modifier.weight(1f)) {
            GridPlayerCell(
                slot = slots.getOrNull(2),
                slotIndex = 2,
                focusedSlotIndex = focusedSlotIndex,
                showSelectionBorder = showSelectionBorder,
                showControls = showControls,
                onClick = onSlotClick,
                onFocused = onSlotFocused,
                firstSlotFocusRequester = null,
                firstControlFocusRequester = firstControlFocusRequester,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            GridPlayerCell(
                slot = slots.getOrNull(3),
                slotIndex = 3,
                focusedSlotIndex = focusedSlotIndex,
                showSelectionBorder = showSelectionBorder,
                showControls = showControls,
                onClick = onSlotClick,
                onFocused = onSlotFocused,
                firstSlotFocusRequester = null,
                firstControlFocusRequester = firstControlFocusRequester,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
    }
}

@Composable
private fun CenteredCompactLayout(
    slots: List<MultiViewSlot>,
    focusedSlotIndex: Int,
    showSelectionBorder: Boolean,
    showControls: Boolean,
    firstSlotFocusRequester: FocusRequester,
    firstControlFocusRequester: FocusRequester,
    onSlotClick: () -> Unit,
    onSlotFocused: (Int) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center
    ) {
        if (slots.size == 1) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 72.dp),
                contentAlignment = Alignment.Center
            ) {
                GridPlayerCell(
                    slot = slots.first(),
                    slotIndex = slots.first().index,
                    focusedSlotIndex = focusedSlotIndex,
                    showSelectionBorder = showSelectionBorder,
                    showControls = showControls,
                    onClick = onSlotClick,
                    onFocused = onSlotFocused,
                    firstSlotFocusRequester = firstSlotFocusRequester,
                    firstControlFocusRequester = firstControlFocusRequester,
                    modifier = Modifier
                        .fillMaxWidth(0.5f)
                        .aspectRatio(16f / 9f)
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 72.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                slots.forEachIndexed { index, slot ->
                    GridPlayerCell(
                        slot = slot,
                        slotIndex = slot.index,
                        focusedSlotIndex = focusedSlotIndex,
                        showSelectionBorder = showSelectionBorder,
                        showControls = showControls,
                        onClick = onSlotClick,
                        onFocused = onSlotFocused,
                        firstSlotFocusRequester = if (index == 0) firstSlotFocusRequester else null,
                        firstControlFocusRequester = firstControlFocusRequester,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(16f / 9f)
                    )
                }
            }
        }
    }
}

@Composable
private fun GridPlayerCell(
    slot: MultiViewSlot?,
    slotIndex: Int,
    focusedSlotIndex: Int,
    showSelectionBorder: Boolean,
    showControls: Boolean,
    onClick: () -> Unit,
    onFocused: (Int) -> Unit,
    firstSlotFocusRequester: FocusRequester?,
    firstControlFocusRequester: FocusRequester,
    modifier: Modifier
) {
    PlayerCell(
        slot = slot,
        isFocused = focusedSlotIndex == slotIndex,
        showSelectionBorder = showSelectionBorder,
        onClick = onClick,
        modifier = modifier
            .then(if (firstSlotFocusRequester != null) Modifier.focusRequester(firstSlotFocusRequester) else Modifier)
            .focusProperties {
                canFocus = !showControls
                if (showControls) down = firstControlFocusRequester
            },
        onFocused = { onFocused(slotIndex) }
    )
}

// The grid is black whatever the theme (it frames video), so the ring is the over-video focus token: the plain focus
// color is near-black in light themes and would vanish against the slots.
internal val MultiViewSlotFill = Color(0xFF111111)

@Composable
private fun PlayerCell(
    slot: MultiViewSlot?,
    isFocused: Boolean,
    showSelectionBorder: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    onFocused: () -> Unit
) {
    val showBorder = isFocused && showSelectionBorder
    val ring = AppColors.FocusOverVideo

    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .padding(2.dp)
            .onFocusChanged { if (it.isFocused) onFocused() },
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                border = androidx.compose.foundation.BorderStroke(
                    width = if (showBorder) 4.dp else 0.dp,
                    color = if (showBorder) ring else Color.Transparent
                )
            ),
            // The temporary selection border above fades out after a few seconds; real focus keeps its own ring.
            focusedBorder = Border(
                border = androidx.compose.foundation.BorderStroke(width = 4.dp, color = ring)
            ),
            pressedBorder = Border.None
        ),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MultiViewSlotFill,
            contentColor = Color.White,
            focusedContainerColor = MultiViewSlotFill
        ),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(4.dp))
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            when {
                slot == null || slot.isEmpty -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("+", color = Color(0xFF555555), fontSize = 32.sp)
                        Text(
                            text = androidx.compose.ui.res.stringResource(R.string.multiview_empty_slot),
                            color = Color(0xFF555555),
                            fontSize = 12.sp
                        )
                    }
                }

                slot.isLoading -> {
                    CircularProgressIndicator(
                        color = Color(0xFF4CAF50),
                        modifier = Modifier.size(32.dp)
                    )
                }

                slot.hasError -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("!", color = Color(0xFFFF5252), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = androidx.compose.ui.res.stringResource(R.string.multiview_stream_error),
                            color = Color(0xFFFF5252),
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                        if (!slot.errorMessage.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = slot.errorMessage,
                                color = Color(0xFFFFB3B3),
                                fontSize = 10.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                !slot.performanceBlockedReason.isNullOrBlank() -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.multiview_policy_blocked),
                            color = Color(0xFFFFC107),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = slot.performanceBlockedReason.orEmpty(),
                            color = Color(0xFFFFE082),
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }

                else -> {
                    val engine = slot.playerEngine
                    if (engine != null) {
                        PlayerRenderView(
                            playerEngine = engine,
                            resizeMode = PlayerSurfaceResizeMode.FILL,
                            surfaceType = PlayerRenderSurfaceType.SURFACE_VIEW,
                            modifier = Modifier.fillMaxSize(),
                            configureView = {
                                isFocusable = false
                                isFocusableInTouchMode = false
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            }
                        )
                    }

                    // Buffering indicator for active streams
                    val playbackState = slot.playerEngine?.playbackState?.collectAsStateWithLifecycle()
                    if (playbackState?.value == com.streamvault.player.PlaybackState.BUFFERING) {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier
                                .size(20.dp)
                                .align(Alignment.TopStart)
                                .padding(6.dp),
                            strokeWidth = 2.dp
                        )
                    }

                    if (isFocused && !slot.isEmpty) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (slot.isAudioPinned) {
                                    stringResource(R.string.multiview_audio_pinned_badge)
                                } else {
                                    stringResource(R.string.multiview_audio_badge)
                                },
                                color = Primary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .background(Color.Black.copy(alpha = 0.5f))
                            .padding(4.dp)
                    ) {
                        Text(
                            text = slot.title,
                            color = Color.White,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiViewControlHud(
    focused: MultiViewSlot?,
    uiState: MultiViewUiState,
    firstControlFocusRequester: FocusRequester,
    onShowReplacementPicker: () -> Unit,
    onRemoveFocusedSlot: () -> Unit,
    onClearPinnedAudio: () -> Unit,
    onPinAudioToFocusedSlot: () -> Unit,
    onLoadPreset: (Int) -> Unit,
    onSavePreset: (Int) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.58f), BrowseShapes.Panel)
            .border(1.dp, Color.White.copy(alpha = 0.08f), BrowseShapes.Panel)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(
                    R.string.multiview_policy_summary,
                    stringResource(uiState.performancePolicy.tier.labelRes()),
                    uiState.performancePolicy.maxActiveSlots
                ),
                color = Color.White.copy(alpha = 0.86f),
                style = MaterialTheme.typography.labelMedium
            )
            Text(text = "•", color = Color.White.copy(alpha = 0.42f))
            Text(
                text = stringResource(
                    R.string.multiview_telemetry_snapshot,
                    uiState.telemetry.activeSlots,
                    uiState.telemetry.standbySlots,
                    uiState.telemetry.bufferingSlots,
                    uiState.telemetry.errorSlots
                ),
                color = Color.White.copy(alpha = 0.78f),
                style = MaterialTheme.typography.bodySmall
            )
        }

        if (focused != null && focused.title.isNotBlank()) {
            Text(
                text = stringResource(R.string.multiview_focused_prefix, focused.title),
                color = Primary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(
                onClick = onShowReplacementPicker,
                enabled = uiState.replacementCandidates.isNotEmpty(),
                modifier = Modifier.focusRequester(firstControlFocusRequester)
            ) {
                Text(stringResource(R.string.multiview_replace_slot))
            }
            TvButton(
                onClick = onRemoveFocusedSlot,
                enabled = focused != null && !focused.isEmpty
            ) {
                Text(stringResource(R.string.multiview_remove_slot))
            }
            if (uiState.pinnedAudioSlotIndex == uiState.focusedSlotIndex) {
                TvButton(onClick = onClearPinnedAudio) {
                    Text(stringResource(R.string.multiview_audio_follow_focus))
                }
            } else {
                TvButton(
                    onClick = onPinAudioToFocusedSlot,
                    enabled = focused != null && !focused.isEmpty
                ) {
                    Text(stringResource(R.string.multiview_pin_audio))
                }
            }
        }

        if (uiState.presets.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                uiState.presets.forEach { preset ->
                    val presetLabel = stringResource(R.string.multiview_preset_label, preset.index + 1)
                    TvButton(onClick = { onLoadPreset(preset.index) }) {
                        Text(
                            text = if (preset.isPopulated) {
                                stringResource(R.string.multiview_preset_label_count, preset.index + 1, preset.channelCount)
                            } else {
                                presetLabel
                            }
                        )
                    }
                    TvButton(onClick = { onSavePreset(preset.index) }) {
                        Text(text = stringResource(R.string.multiview_preset_save, preset.index + 1))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReplaceSlotDialog(
    pickerState: MultiViewPickerState,
    parentalControlLevel: Int,
    onDismiss: () -> Unit,
    onSelectCategory: (com.streamvault.domain.model.Category) -> Unit,
    onBackToCategories: () -> Unit,
    onUpdateSearch: (String) -> Unit,
    onVerifyPin: suspend (String) -> MultiViewPinResult,
    onUnlockCategory: (Long) -> Unit,
    isChannelLocked: (com.streamvault.domain.model.Channel) -> Boolean,
    onUnlockChannel: (com.streamvault.domain.model.Channel) -> Unit,
    onReplace: (com.streamvault.domain.model.Channel) -> Unit
) {
    var catSearch by remember { mutableStateOf("") }
    val selectedCategory = pickerState.selectedCategory
    val searchQuery = if (selectedCategory == null) catSearch else pickerState.searchQuery
    val onSearchChange: (String) -> Unit = if (selectedCategory == null) {
        { catSearch = it }
    } else {
        onUpdateSearch
    }

    // Parental PIN state
    val scope = rememberCoroutineScope()
    val incorrectPinMessage = stringResource(R.string.home_incorrect_pin)
    val pinNotSetMessage = stringResource(R.string.player_parental_pin_not_set)
    val context = LocalContext.current
    var showPinDialog by remember { mutableStateOf(false) }
    var pinError by remember { mutableStateOf<String?>(null) }
    var pendingLockedCategory by remember { mutableStateOf<com.streamvault.domain.model.Category?>(null) }
    var pendingLockedChannel by remember { mutableStateOf<com.streamvault.domain.model.Channel?>(null) }

    fun isCategoryLocked(cat: com.streamvault.domain.model.Category): Boolean =
        parentalControlLevel in 1..2 && (cat.isAdult || cat.isUserProtected)

    PremiumDialog(
        title = if (selectedCategory == null) stringResource(R.string.multiview_replace_title) else selectedCategory.localizedName(),
        subtitle = if (selectedCategory == null) stringResource(R.string.multiview_replace_subtitle) else null,
        onDismissRequest = onDismiss,
        widthFraction = 0.62f,
        content = {
            // Read inside the dialog content: out here it would be the parent window's manager and move focus
            // among the slots behind the dialog.
            val focusManager = LocalFocusManager.current
            val palette = BrowseColors.current
            var searchFocused by remember { mutableStateOf(false) }
            val searchColors = remember(palette, searchFocused) {
                inputFieldColors(palette, searchFocused, premiumDialogFieldBackdrops(palette))
            }
            // Search bar
            BasicTextField(
                value = searchQuery,
                onValueChange = onSearchChange,
                modifier = Modifier
                    .fillMaxWidth()
                    // Back only hides the keyboard on a TV and leaves the field consuming Up and Down, so the
                    // results below were unreachable until Tab. Leave by direction; the text is already applied.
                    .onPreviewKeyEvent { event ->
                        if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                        when (event.nativeKeyEvent.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> focusManager.moveFocus(FocusDirection.Up)
                            KeyEvent.KEYCODE_DPAD_DOWN -> focusManager.moveFocus(FocusDirection.Down)
                            else -> false
                        }
                    }
                    .onFocusChanged { searchFocused = it.isFocused }
                    .background(searchColors.container, BrowseShapes.Artwork)
                    .then(if (searchFocused) Modifier.border(2.dp, FocusBorder, BrowseShapes.Artwork) else Modifier)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = searchColors.text),
                singleLine = true,
                cursorBrush = SolidColor(searchColors.cursor),
                decorationBox = { innerTextField ->
                    Box {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(
                                    if (selectedCategory == null) R.string.multiview_search_categories_hint else R.string.multiview_search_channels_hint
                                ),
                                color = searchColors.placeholder,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        innerTextField()
                    }
                }
            )

            when {
                pickerState.isLoading -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(240.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = Primary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                selectedCategory == null -> {
                    val filtered = if (catSearch.isBlank()) pickerState.categories
                        else pickerState.categories.filter {
                            it.localizedName().contains(catSearch, ignoreCase = true) ||
                                it.providerLabel?.contains(catSearch, ignoreCase = true) == true
                        }
                    if (filtered.isEmpty()) {
                        Text(
                            text = stringResource(R.string.multiview_no_categories),
                            color = palette.textSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        FocusSafeLazyColumn(
                            modifier = Modifier.height(320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filtered, key = { it.id }) { category ->
                                val locked = isCategoryLocked(category)
                                // One-line button: a combined source's provider follows the category name.
                                val name = listOfNotNull(category.localizedName(), category.providerLabel).joinToString(" · ")
                                PremiumDialogActionButton(
                                    label = if (locked) "\uD83D\uDD12 $name" else name,
                                    onClick = {
                                        if (locked) {
                                            pendingLockedCategory = category
                                            pinError = null
                                            showPinDialog = true
                                        } else {
                                            onSelectCategory(category)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
                else -> {
                    val filtered = pickerState.filteredChannels
                    if (filtered.isEmpty() && !pickerState.isLoading) {
                        Text(
                            text = stringResource(R.string.multiview_no_channels),
                            color = palette.textSecondary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        FocusSafeLazyColumn(
                            modifier = Modifier.height(320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filtered, key = { it.id }) { channel ->
                                PremiumDialogActionButton(
                                    label = channel.name,
                                    onClick = {
                                        if (isChannelLocked(channel)) {
                                            pendingLockedChannel = channel
                                            pinError = null
                                            showPinDialog = true
                                        } else {
                                            onReplace(channel)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        },
        footer = {
            if (selectedCategory != null) {
                PremiumDialogFooterButton(
                    label = stringResource(R.string.multiview_replace_back),
                    onClick = onBackToCategories
                )
            }
            PremiumDialogFooterButton(
                label = stringResource(R.string.settings_cancel),
                onClick = onDismiss
            )
        }
    )

    if (showPinDialog) {
        PinEntryDialog(
            title = stringResource(R.string.pin_dialog_title),
            cancelLabel = stringResource(R.string.pin_dialog_cancel),
            onDismissRequest = {
                showPinDialog = false
                pinError = null
                pendingLockedCategory = null
                pendingLockedChannel = null
            },
            onPinEntered = { pin ->
                scope.launch {
                    when (val result = onVerifyPin(pin)) {
                        MultiViewPinResult.Accepted -> {
                            val cat = pendingLockedCategory
                            if (cat != null) {
                                onUnlockCategory(cat.id)
                                showPinDialog = false
                                pinError = null
                                pendingLockedCategory = null
                                onSelectCategory(cat)
                            }
                            val lockedChannel = pendingLockedChannel
                            if (lockedChannel != null) {
                                onUnlockChannel(lockedChannel)
                                showPinDialog = false
                                pinError = null
                                pendingLockedChannel = null
                                onReplace(lockedChannel)
                            }
                        }
                        MultiViewPinResult.NotSet -> pinError = pinNotSetMessage
                        is MultiViewPinResult.LockedOut -> pinError = context.getString(
                            R.string.player_parental_pin_locked_out,
                            result.minutes
                        )
                        MultiViewPinResult.Incorrect -> pinError = incorrectPinMessage
                    }
                }
            },
            error = pinError
        )
    }
}
