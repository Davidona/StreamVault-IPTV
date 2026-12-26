@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.tv.material3.ExperimentalTvMaterial3Api::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class,
)

package com.streamvault.feature.live.sports

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.components.dialogs.PremiumDialog
import com.streamvault.core.ui.components.dialogs.PremiumDialogFooterButton
import com.streamvault.core.ui.components.phone.PhoneSectionHeader
import com.streamvault.core.ui.components.shell.LocalPhoneContentGutter
import com.streamvault.core.ui.components.streamcheck.StreamCheckBadge
import com.streamvault.core.ui.components.streamcheck.StreamCheckBar
import com.streamvault.core.ui.components.streamcheck.StreamCheckPill
import com.streamvault.core.ui.components.streamcheck.StreamCheckSession
import com.streamvault.core.ui.components.streamcheck.streamCheckLabel
import com.streamvault.core.ui.design.BrowseColors
import com.streamvault.core.ui.design.BrowseShapes
import com.streamvault.core.ui.design.FocusOverflowPadding
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.FocusSafeLazyRow
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.contentOnColor
import com.streamvault.core.ui.design.selectableFocusBorder
import com.streamvault.core.ui.image.ChannelLogoBadge
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvSecondaryButton
import com.streamvault.core.ui.interaction.TvTertiaryButton
import com.streamvault.core.ui.layout.currentAppLayout
import com.streamvault.core.ui.layout.isRoomyPhoneLayout
import com.streamvault.core.ui.layout.isWidePhoneLayout
import com.streamvault.domain.model.Channel
import com.streamvault.domain.streamcheck.rankedByCheck
import com.streamvault.domain.sports.provider.ProviderAttributionFormat
import com.streamvault.domain.sports.provider.ProviderStandingGroup
import com.streamvault.feature.live.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Smallest touch target (chips, buttons, link text). */
private val SportsTouchTarget = 48.dp

/** Smallest height of a list row (phone plan, section 3.3). */
private val SportsRowMinHeight = 56.dp

private val SportsChipIconSize = 18.dp
private val SportsRowIconSize = 24.dp
private val SportsChannelLogoSize = 28.dp
private val SportsPickerLogoSize = 40.dp
private val SportsFixtureLogoSize = 32.dp
private val SportsFixtureLogoSizeRoomy = 40.dp
private val SportsFeaturedLogoSize = 40.dp
private val SportsFeaturedLogoSizeRoomy = 48.dp
private val SportsArtworkSize = 48.dp
private val SportsChipDividerWidth = 1.dp
private val SportsChipDividerHeight = 24.dp

/** Widest the search field, the featured card and an action row grow, so a tablet does not stretch them. */
private val SportsSearchFieldMaxWidth = 640.dp
private val SportsFeaturedMaxWidth = 720.dp
private val SportsActionMaxWidth = 420.dp
private val SportsLoadActionMaxWidth = 168.dp

/** Loading, empty and error states stay a readable column on a tablet. */
private val SportsStateMaxWidth = 480.dp
private val SportsStateMinHeight = 200.dp
private val SportsStateIndicatorSize = 32.dp
private val SportsStateIndicatorStroke = 2.dp
private val SportsStateIconSize = 54.dp

private val SportsStandingsRowHeight = 48.dp
private val SportsStandingsRankWidth = 36.dp
private val SportsStandingsTeamWidth = 128.dp
private val SportsStandingsValueWidth = 72.dp

/** A card in a list shows this many channel buttons; the rest are in the event details. */
private const val SportsCardChannelLimit = 2

private data class PhoneLeagueOption(val id: String, val label: String)

/**
 * Chooses the layout of the Sports screen: the phone layouts get [SportsHubPhoneContent], the television and a
 * tablet on its side keep [SportsHubContent] exactly as it was.
 */
@Composable
internal fun SportsHubLayoutContent(
    state: SportsHubUiState,
    onRetry: () -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSetSportIncluded: (SportType, Boolean) -> Unit,
    onSetLeagueIncluded: (String, Boolean) -> Unit,
    onResetInclusions: () -> Unit,
    onSelectTimeRange: (SportsTimeRange) -> Unit,
    onSelectSportFilter: (SportsSportFilter) -> Unit,
    onSelectLeagueFilter: (String?) -> Unit,
    onSearchChannels: suspend (SportsEvent, String) -> List<SportsBroadcast>,
    onRememberChannelForEvent: suspend (SportsEvent, SportsBroadcast) -> Boolean,
    onForgetChannelForEvent: suspend (SportsEvent) -> Unit,
    onLoadStandings: suspend (SportsEvent) -> LoadedSportsStandings?,
    onLoadExtraDetails: suspend (SportsEvent) -> LoadedSportsEventExtraDetails?,
    onPlayBroadcast: (SportsBroadcast) -> Unit,
    channelChecks: ChannelChecksUi = ChannelChecksUi(),
) {
    if (currentAppLayout().isPhone) {
        SportsHubPhoneContent(
            state = state,
            onRetry = onRetry,
            onSearchQueryChanged = onSearchQueryChanged,
            onSetSportIncluded = onSetSportIncluded,
            onSetLeagueIncluded = onSetLeagueIncluded,
            onResetInclusions = onResetInclusions,
            onSelectTimeRange = onSelectTimeRange,
            onSelectSportFilter = onSelectSportFilter,
            onSelectLeagueFilter = onSelectLeagueFilter,
            onSearchChannels = onSearchChannels,
            onRememberChannelForEvent = onRememberChannelForEvent,
            onForgetChannelForEvent = onForgetChannelForEvent,
            onLoadStandings = onLoadStandings,
            onLoadExtraDetails = onLoadExtraDetails,
            onPlayBroadcast = onPlayBroadcast,
            channelChecks = channelChecks,
        )
    } else {
        SportsHubContent(
            state = state,
            onRetry = onRetry,
            onSearchQueryChanged = onSearchQueryChanged,
            onSetSportIncluded = onSetSportIncluded,
            onSetLeagueIncluded = onSetLeagueIncluded,
            onResetInclusions = onResetInclusions,
            onSelectTimeRange = onSelectTimeRange,
            onSelectSportFilter = onSelectSportFilter,
            onSelectLeagueFilter = onSelectLeagueFilter,
            onSearchChannels = onSearchChannels,
            onRememberChannelForEvent = onRememberChannelForEvent,
            onForgetChannelForEvent = onForgetChannelForEvent,
            onLoadStandings = onLoadStandings,
            onLoadExtraDetails = onLoadExtraDetails,
            onPlayBroadcast = onPlayBroadcast,
            channelChecks = channelChecks,
        )
    }
}

/** Padding that puts content on the screen gutter: the shell already pads by [LocalPhoneContentGutter]. */
@Composable
private fun sportsInnerGutter(): Dp =
    (LocalAppSpacing.current.screenGutter - LocalPhoneContentGutter.current).coerceAtLeast(0.dp)

/** `edgeBleed` for a `FocusSafeLazyColumn` whose rows must be able to reach the screen edges. */
@Composable
private fun sportsListEdgeBleed(): Dp = (LocalPhoneContentGutter.current - FocusOverflowPadding).coerceAtLeast(0.dp)

/**
 * The Sports screen on phones (phone plan, section 7.10): search and filters on top, the featured event as one
 * card, then the events as full-width cards (two columns when the window is wide). Event details and the manual
 * channel picker are sheets. State and callbacks are the television screen's.
 */
@Composable
internal fun SportsHubPhoneContent(
    state: SportsHubUiState,
    onRetry: () -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onSetSportIncluded: (SportType, Boolean) -> Unit,
    onSetLeagueIncluded: (String, Boolean) -> Unit,
    onResetInclusions: () -> Unit,
    onSelectTimeRange: (SportsTimeRange) -> Unit,
    onSelectSportFilter: (SportsSportFilter) -> Unit,
    onSelectLeagueFilter: (String?) -> Unit,
    onSearchChannels: suspend (SportsEvent, String) -> List<SportsBroadcast>,
    onRememberChannelForEvent: suspend (SportsEvent, SportsBroadcast) -> Boolean,
    onForgetChannelForEvent: suspend (SportsEvent) -> Unit,
    onLoadStandings: suspend (SportsEvent) -> LoadedSportsStandings?,
    onLoadExtraDetails: suspend (SportsEvent) -> LoadedSportsEventExtraDetails?,
    onPlayBroadcast: (SportsBroadcast) -> Unit,
    channelChecks: ChannelChecksUi = ChannelChecksUi(),
) {
    var detailsEvent by remember { mutableStateOf<SportsEvent?>(null) }
    var manualPickerEvent by remember { mutableStateOf<SportsEvent?>(null) }
    var inclusionsOpen by rememberSaveable { mutableStateOf(false) }
    var leagueSheetOpen by rememberSaveable { mutableStateOf(false) }
    val actionScope = rememberCoroutineScope()
    val spacing = LocalAppSpacing.current
    val inner = sportsInnerGutter()
    val shellGutter = LocalPhoneContentGutter.current
    val wide = isWidePhoneLayout()
    val localizedLeagueNames = sportsLeagueLabels()
    val fallbackLeague = stringResource(R.string.nav_sports)
    val allLeaguesLabel = stringResource(R.string.live_sports_filter_all_leagues)
    val visibleEvents = state.events.filter { it.matchesDiscovery(state) }
    val availableLeagues = state.events.asSequence()
        .filter {
            it.matches(state.selectedSportFilter) && it.sport.discoveryKey !in state.excludedSports &&
                it.leagueFilterKey !in state.excludedLeagues
        }
        .mapNotNull { event ->
            event.leagueFilterKey?.let { key ->
                PhoneLeagueOption(key, event.localizedLeagueName(localizedLeagueNames).orEmpty())
            }
        }
        .filter { it.label.isNotBlank() }
        .distinctBy(PhoneLeagueOption::id)
        .sortedBy { it.label }
        .toList()
    val selectedLeagueLabel = availableLeagues.firstOrNull { it.id == state.selectedLeagueFilter }?.label
        ?: state.selectedLeagueFilter?.let { state.knownLeagues[it] }
    val showDate = state.selectedTimeRange == SportsTimeRange.UPCOMING

    FocusSafeLazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = inner, end = inner, bottom = spacing.md),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
        fadeHeight = 0.dp,
        edgeBleed = sportsListEdgeBleed(),
    ) {
        item(key = "sports-search") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SearchInput(
                    value = state.searchQuery,
                    onValueChange = onSearchQueryChanged,
                    placeholder = stringResource(R.string.live_sports_search_events),
                    modifier = Modifier.weight(1f).widthIn(max = SportsSearchFieldMaxWidth),
                )
                val inclusionsLabel = stringResource(R.string.live_sports_inclusions)
                TvSecondaryButton(
                    onClick = { inclusionsOpen = true },
                    modifier = Modifier
                        .widthIn(min = SportsTouchTarget)
                        .semantics { contentDescription = inclusionsLabel },
                    minHeight = SportsTouchTarget,
                    contentPadding = PaddingValues(horizontal = spacing.sm, vertical = spacing.xs),
                ) {
                    Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(SportsRowIconSize))
                    if (wide) {
                        Spacer(Modifier.width(spacing.xs))
                        Text(
                            text = inclusionsLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        item(key = "sports-filters") {
            // One row for the time range, the sports and the league; it slides off both screen edges.
            FocusSafeLazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = inner),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                edgeGutterStart = shellGutter,
                edgeGutterEnd = shellGutter,
                fadeWidth = 0.dp,
            ) {
                items(SportsTimeRange.entries, key = { "time-${it.name}" }) { range ->
                    PhoneChip(
                        text = stringResource(range.labelRes()),
                        selected = state.selectedTimeRange == range,
                        onClick = { onSelectTimeRange(range) },
                    )
                }
                item(key = "divider-sport") { PhoneChipDivider() }
                items(SportsSportFilter.entries, key = { "sport-${it.name}" }) { filter ->
                    PhoneChip(
                        text = stringResource(filter.labelRes()),
                        selected = state.selectedSportFilter == filter,
                        onClick = { onSelectSportFilter(filter) },
                    )
                }
                if (availableLeagues.isNotEmpty() || state.selectedLeagueFilter != null) {
                    item(key = "divider-league") { PhoneChipDivider() }
                    item(key = "league") {
                        PhoneChip(
                            text = selectedLeagueLabel ?: allLeaguesLabel,
                            selected = state.selectedLeagueFilter != null,
                            onClick = { leagueSheetOpen = true },
                            trailingIcon = Icons.Default.ExpandMore,
                        )
                    }
                }
            }
        }
        state.providerIssue?.takeUnless { state.isLoading }?.let { issue ->
            item(key = "sports-provider-issue") {
                PhoneStatusText(stringResource(sportsProviderIssueMessage(issue)))
            }
        }
        when {
            state.isLoading -> item(key = "sports-loading") { PhoneSportsLoadingState() }
            state.hasError -> item(key = "sports-error") { PhoneSportsErrorState(onRetry) }
            visibleEvents.isEmpty() -> item(key = "sports-empty") { PhoneSportsEmptyState() }
            else -> {
                val leagueGroups = visibleEvents.groupBy { event ->
                    event.leagueFilterKey ?: event.categoryLabel?.let {
                        "category:${SportsTextNormalizer.normalize(it)}"
                    } ?: "category:sports"
                }.map { (key, events) ->
                    val label = events.firstNotNullOfOrNull { it.localizedLeagueName(localizedLeagueNames) }
                        ?: events.firstNotNullOfOrNull { it.categoryLabel }
                        ?: fallbackLeague
                    Triple(key, label, events)
                }.sortedWith(compareBy<Triple<String, String, List<SportsEvent>>> {
                    it.third.none { event -> event.leagueInfo != null || event.league != null }
                }.thenByDescending { it.third.size })
                val leadEvents = leagueGroups.first().third
                val featured = sportsFeaturedEvent(leadEvents)
                item(key = "sports-featured") {
                    PhoneFeaturedEvent(
                        event = featured,
                        isLive = featured.isLiveAt(state.nowMillis),
                        showDate = showDate,
                        onShowDetails = { detailsEvent = it },
                        onPlayBroadcast = onPlayBroadcast,
                    )
                }
                leagueGroups.forEach { (leagueKey, league, events) ->
                    // The featured event is the card above; it is not repeated in its league.
                    val rest = events.filter { it.id != featured.id }
                    if (rest.isEmpty()) return@forEach
                    item(key = "league-header:$leagueKey") {
                        PhoneSectionHeader(title = league)
                    }
                    if (wide) {
                        items(rest.chunked(2), key = { pair -> "league:$leagueKey:${pair.first().id}" }) { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(spacing.cardGap),
                                verticalAlignment = Alignment.Top,
                            ) {
                                pair.forEach { event ->
                                    PhoneEventCard(
                                        event = event,
                                        isLive = event.isLiveAt(state.nowMillis),
                                        showDate = showDate,
                                        onShowDetails = { detailsEvent = it },
                                        onPlayBroadcast = onPlayBroadcast,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    } else {
                        items(rest, key = { "league:$leagueKey:${it.id}" }) { event ->
                            PhoneEventCard(
                                event = event,
                                isLive = event.isLiveAt(state.nowMillis),
                                showDate = showDate,
                                onShowDetails = { detailsEvent = it },
                                onPlayBroadcast = onPlayBroadcast,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }

    if (inclusionsOpen) {
        PhoneInclusionsSheet(
            state = state,
            onSport = onSetSportIncluded,
            onLeague = onSetLeagueIncluded,
            onReset = onResetInclusions,
            onDismiss = { inclusionsOpen = false },
        )
    }
    if (leagueSheetOpen) {
        PhoneLeagueSheet(
            leagues = availableLeagues,
            selected = state.selectedLeagueFilter,
            onSelect = { id ->
                onSelectLeagueFilter(id)
                leagueSheetOpen = false
            },
            onDismiss = { leagueSheetOpen = false },
        )
    }
    detailsEvent?.let { selected ->
        val event = state.events.firstOrNull { it.id == selected.id } ?: selected
        PhoneEventDetailsSheet(
            event = event,
            nowMillis = state.nowMillis,
            channelChecks = channelChecks,
            onLoadStandings = onLoadStandings,
            onLoadExtraDetails = onLoadExtraDetails,
            onDismiss = { detailsEvent = null },
            onFindAnotherChannel = {
                detailsEvent = null
                manualPickerEvent = event
            },
            onForgetChoice = {
                actionScope.launch {
                    onForgetChannelForEvent(event)
                    detailsEvent = null
                }
            },
            onPlayBroadcast = { broadcast ->
                detailsEvent = null
                onPlayBroadcast(broadcast)
            },
        )
    }
    manualPickerEvent?.let { event ->
        PhoneManualChannelPickerSheet(
            event = event,
            onDismiss = { manualPickerEvent = null },
            onSearchChannels = onSearchChannels,
            onUseForEvent = { broadcast ->
                actionScope.launch {
                    if (onRememberChannelForEvent(event, broadcast)) {
                        manualPickerEvent = null
                        onPlayBroadcast(broadcast)
                    }
                }
            },
        )
    }
}

private fun SportsTimeRange.labelRes(): Int = when (this) {
    SportsTimeRange.ON_NOW -> R.string.live_sports_on_now
    SportsTimeRange.TODAY -> R.string.epg_day_today
    SportsTimeRange.UPCOMING -> R.string.live_sports_upcoming
}

private fun SportsSportFilter.labelRes(): Int = when (this) {
    SportsSportFilter.ALL -> R.string.home_quick_filters_all
    SportsSportFilter.FOOTBALL -> R.string.live_sports_filter_football
    SportsSportFilter.BASKETBALL -> R.string.live_sports_filter_basketball
    SportsSportFilter.MOTORSPORT -> R.string.live_sports_filter_motorsport
    SportsSportFilter.OTHER -> R.string.live_sports_filter_other
}

// -- Chips ------------------------------------------------------------------------------------------------------

/**
 * A 48dp chip. The selected one is marked by a check, bold text and the selected fill, never by the fill alone;
 * the others rest on the control fill with no stroke.
 */
@Composable
private fun PhoneChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: ImageVector? = null,
) {
    val spacing = LocalAppSpacing.current
    val container = if (selected) BrowseColors.SelectedContainer else BrowseColors.ControlContainer
    val content = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.semantics {
            this.selected = selected
            role = Role.RadioButton
        },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = container,
            focusedContentColor = content,
            pressedContainerColor = if (selected) container else BrowseColors.SurfaceEmphasis,
            pressedContentColor = if (selected) content else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(CircleShape),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = SportsTouchTarget)
                .padding(horizontal = spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            if (selected) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SportsChipIconSize))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (trailingIcon != null) {
                Icon(trailingIcon, contentDescription = null, modifier = Modifier.size(SportsChipIconSize))
            }
        }
    }
}

@Composable
private fun PhoneChipDivider() {
    Box(
        Modifier
            .size(width = SportsChipDividerWidth, height = SportsChipDividerHeight)
            .background(BrowseColors.Divider),
    )
}

// -- Featured event and cards -----------------------------------------------------------------------------------

@Composable
private fun phoneRowColors() = ClickableSurfaceDefaults.colors(
    containerColor = BrowseColors.SurfaceElevated,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.SurfaceEmphasis,
    focusedContentColor = BrowseColors.TextPrimary,
    pressedContainerColor = BrowseColors.SurfaceEmphasis,
    pressedContentColor = BrowseColors.TextPrimary,
)

@Composable
private fun phoneTapAreaColors() = ClickableSurfaceDefaults.colors(
    containerColor = Color.Transparent,
    contentColor = BrowseColors.TextPrimary,
    focusedContainerColor = BrowseColors.SurfaceEmphasis,
    focusedContentColor = BrowseColors.TextPrimary,
    pressedContainerColor = BrowseColors.SurfaceEmphasis,
    pressedContentColor = BrowseColors.TextPrimary,
)

/** The part of a card that opens the event details: eyebrow, fixture and time. */
@Composable
private fun PhoneEventTapArea(
    event: SportsEvent,
    isLive: Boolean,
    showDate: Boolean,
    featured: Boolean,
    onShowDetails: (SportsEvent) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = { onShowDetails(event) },
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = phoneTapAreaColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            PhoneEventEyebrow(event, isLive)
            PhoneFixture(event, featured = featured)
            Text(
                text = formatEventTime(event, showDate),
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneFeaturedEvent(
    event: SportsEvent,
    isLive: Boolean,
    showDate: Boolean,
    onShowDetails: (SportsEvent) -> Unit,
    onPlayBroadcast: (SportsBroadcast) -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val broadcast = event.broadcastsForPresentation().firstOrNull()
    Column(
        modifier = Modifier
            .widthIn(max = SportsFeaturedMaxWidth)
            .fillMaxWidth()
            .clip(BrowseShapes.Panel)
            .background(Brush.horizontalGradient(listOf(BrowseColors.SurfaceEmphasis, BrowseColors.Surface)))
            .padding(spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        PhoneEventTapArea(event, isLive, showDate, featured = true, onShowDetails = onShowDetails)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Text(
                text = sportsDescriptionForPresentation(event.description).ifBlank { event.title },
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            PhoneProviderCredits(event)
            FlowRow(
                modifier = Modifier.widthIn(max = SportsActionMaxWidth).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                // The one filled primary of the screen.
                if (broadcast != null) {
                    PhoneChannelButton(
                        channel = broadcast.channel,
                        primary = true,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onPlayBroadcast(broadcast) },
                    )
                }
                TvSecondaryButton(
                    onClick = { onShowDetails(event) },
                    minHeight = SportsTouchTarget,
                    contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
                ) {
                    Text(
                        text = stringResource(R.string.epg_program_details_show),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = stringResource(R.string.live_sports_channel_choices, event.broadcasts.size),
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextSecondary,
            )
            Spacer(Modifier.height(spacing.xxs))
        }
    }
}

@Composable
private fun PhoneEventCard(
    event: SportsEvent,
    isLive: Boolean,
    showDate: Boolean,
    onShowDetails: (SportsEvent) -> Unit,
    onPlayBroadcast: (SportsBroadcast) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalAppSpacing.current
    val broadcasts = event.broadcastsForPresentation()
    Column(
        modifier = modifier
            .clip(BrowseShapes.Panel)
            .background(BrowseColors.SurfaceElevated)
            .padding(spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        PhoneEventTapArea(event, isLive, showDate, featured = false, onShowDetails = onShowDetails)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            PhoneProviderCredits(event)
            if (broadcasts.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    broadcasts.take(SportsCardChannelLimit).forEach { broadcast ->
                        key(broadcast.channelIdentityKey()) {
                            PhoneChannelButton(
                                channel = broadcast.channel,
                                primary = false,
                                onClick = { onPlayBroadcast(broadcast) },
                            )
                        }
                    }
                }
                if (broadcasts.size > SportsCardChannelLimit) {
                    Text(
                        text = stringResource(R.string.live_sports_channel_choices, event.broadcasts.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowseColors.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.height(spacing.xxs))
        }
    }
}

/** League, then a text "LIVE" label (so live never rests on colour), then the provider's live detail. */
@Composable
private fun PhoneEventEyebrow(event: SportsEvent, isLive: Boolean) {
    val spacing = LocalAppSpacing.current
    val leagueLabel = event.localizedLeagueName(sportsLeagueLabels())
        ?: event.categoryLabel ?: stringResource(R.string.nav_sports)
    val liveDetail = event.provenance.status?.value?.let { sportsStatusText(it) }.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xxs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = leagueLabel,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (isLive) PhoneLiveBadge()
        }
        if (liveDetail.isNotEmpty()) {
            Text(
                text = liveDetail,
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneLiveBadge() {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(BrowseColors.Live)
            .padding(horizontal = spacing.xs, vertical = spacing.xxs),
    ) {
        Text(
            text = stringResource(R.string.live_sports_live_badge),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = contentOnColor(BrowseColors.Live),
            maxLines = 1,
        )
    }
}

@Composable
private fun PhoneFixture(event: SportsEvent, featured: Boolean, modifier: Modifier = Modifier) {
    val spacing = LocalAppSpacing.current
    val roomy = isRoomyPhoneLayout()
    val logoSize = when {
        featured && roomy -> SportsFeaturedLogoSizeRoomy
        featured -> SportsFeaturedLogoSize
        roomy -> SportsFixtureLogoSizeRoomy
        else -> SportsFixtureLogoSize
    }
    val nameStyle = if (featured) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        if (event.competitors.size == 2) {
            event.competitors.forEach { competitor ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    ChannelLogoBadge(
                        channelName = competitor.displayName,
                        logoUrl = competitor.logoUrl,
                        modifier = Modifier.size(logoSize),
                        shape = CircleShape,
                        backgroundColor = BrowseColors.Brand.copy(alpha = 0.14f),
                        textStyle = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = competitor.displayName,
                        modifier = Modifier.weight(1f),
                        style = nameStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = BrowseColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    event.scoreFor(competitor)?.let { score ->
                        val stale = event.provenance.score?.isStale == true
                        Text(
                            text = score,
                            style = nameStyle,
                            // A stale score steps back by weight as well as ink, so it never reads by colour alone.
                            fontWeight = if (stale) FontWeight.Normal else FontWeight.Bold,
                            color = if (stale) BrowseColors.TextSecondary else BrowseColors.TextPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        } else {
            Text(
                text = event.title,
                style = nameStyle,
                fontWeight = FontWeight.SemiBold,
                color = BrowseColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            event.session?.let { session ->
                Text(
                    text = session.localizedLabel(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A 48dp "watch on this channel" button: the primary on the featured event, secondary everywhere else. */
@Composable
private fun PhoneChannelButton(
    channel: Channel,
    primary: Boolean,
    modifier: Modifier = Modifier,
    checkBadge: StreamCheckBadge? = null,
    onClick: () -> Unit,
) {
    val spacing = LocalAppSpacing.current
    val playLabel = stringResource(R.string.live_sports_play_channel_content_description, channel.name)
    val accessibilityLabel = listOfNotNull(playLabel, checkBadge?.let { streamCheckLabel(it) }).joinToString(". ")
    val buttonModifier = modifier.semantics { contentDescription = accessibilityLabel }
    val padding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs)
    val label: @Composable RowScope.() -> Unit = {
        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(SportsRowIconSize))
        Spacer(Modifier.width(spacing.xs))
        ChannelLogoBadge(
            channelName = channel.name,
            logoUrl = channel.logoUrl,
            modifier = Modifier.size(SportsChannelLogoSize),
            textStyle = MaterialTheme.typography.labelMedium,
        )
        Spacer(Modifier.width(spacing.xs))
        Column(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(spacing.xxs),
        ) {
            Text(
                text = channel.name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            checkBadge?.let { StreamCheckPill(it) }
        }
    }
    if (primary) {
        TvButton(
            onClick = onClick,
            modifier = buttonModifier.heightIn(min = SportsTouchTarget),
            colors = browsePrimaryButtonColors(),
            contentPadding = padding,
            content = label,
        )
    } else {
        TvSecondaryButton(
            onClick = onClick,
            modifier = buttonModifier,
            minHeight = SportsTouchTarget,
            contentPadding = padding,
            content = label,
        )
    }
}

// -- Credits ----------------------------------------------------------------------------------------------------

@Composable
private fun PhoneProviderCredits(event: SportsEvent) {
    event.attributionCredits.forEach { attribution -> PhoneAttributionLine(attribution) }
}

@Composable
private fun PhoneAttributionLine(attribution: SportsAttributionCredit, modifier: Modifier = Modifier) {
    if (attribution.format == ProviderAttributionFormat.ODBL && attribution.licenseUrl != null) {
        val uriHandler = LocalUriHandler.current
        Column(modifier = modifier) {
            PhoneLinkText(attributionText(attribution)) { attribution.sourceUrl?.let(uriHandler::openUri) }
            PhoneLinkText(stringResource(R.string.live_sports_odbl_license_name)) {
                uriHandler.openUri(attribution.licenseUrl)
            }
        }
    } else {
        Text(
            text = attributionText(attribution),
            modifier = modifier,
            style = MaterialTheme.typography.labelMedium,
            color = BrowseColors.TextSecondary,
        )
    }
}

/** Underlined link text with a 48dp target. */
@Composable
private fun PhoneLinkText(text: String, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.heightIn(min = SportsTouchTarget),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = phoneTapAreaColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Box(
            modifier = Modifier.heightIn(min = SportsTouchTarget).padding(horizontal = spacing.xxs),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = BrowseColors.TextSecondary,
                textDecoration = TextDecoration.Underline,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// -- Event details sheet ----------------------------------------------------------------------------------------

@Composable
private fun PhoneSubheading(text: String) {
    Text(
        text = text,
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = BrowseColors.TextPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** A heading with its "load" action: standings and extra details are fetched on request. */
@Composable
private fun PhoneLoadSection(title: String, actionLabel: String, onAction: () -> Unit) {
    val spacing = LocalAppSpacing.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Box(Modifier.weight(1f)) { PhoneSubheading(title) }
        TvSecondaryButton(
            onClick = onAction,
            modifier = Modifier.widthIn(max = SportsLoadActionMaxWidth),
            minHeight = SportsTouchTarget,
            contentPadding = PaddingValues(horizontal = spacing.md, vertical = spacing.xs),
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneEventDetailsSheet(
    event: SportsEvent,
    nowMillis: Long,
    channelChecks: ChannelChecksUi,
    onDismiss: () -> Unit,
    onFindAnotherChannel: () -> Unit,
    onForgetChoice: () -> Unit,
    onPlayBroadcast: (SportsBroadcast) -> Unit,
    onLoadStandings: suspend (SportsEvent) -> LoadedSportsStandings?,
    onLoadExtraDetails: suspend (SportsEvent) -> LoadedSportsEventExtraDetails?,
) {
    val displayBroadcasts = event.broadcastsForPresentation().rankedByCheck(channelChecks.ranking) { it.channel }
    StreamCheckSession(running = channelChecks.progress != null, onStop = channelChecks.onStop)
    val loadScope = rememberCoroutineScope()
    var standings by remember(event.id) { mutableStateOf<LoadedSportsStandings?>(null) }
    var standingsLoading by remember(event.id) { mutableStateOf(false) }
    var standingsRequested by remember(event.id) { mutableStateOf(false) }
    var extraDetails by remember(event.id) { mutableStateOf<LoadedSportsEventExtraDetails?>(null) }
    var extraDetailsLoading by remember(event.id) { mutableStateOf(false) }
    var extraDetailsRequested by remember(event.id) { mutableStateOf(false) }
    val spacing = LocalAppSpacing.current
    PremiumDialog(
        title = event.title,
        onDismissRequest = onDismiss,
        content = {
            PhoneEventEyebrow(event, event.isLiveAt(nowMillis))
            PhoneProviderCredits(event)
            PhoneFixture(event, featured = false)
            Text(
                text = formatEventTime(event, showDate = true),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
            )
            PhoneSubheading(stringResource(R.string.live_sports_channel_choices, event.broadcasts.size))
            event.rememberedBroadcast()?.let { broadcast ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                ) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = BrowseColors.TextPrimary,
                        modifier = Modifier.size(SportsChipIconSize),
                    )
                    Text(
                        text = stringResource(R.string.badge_saved),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = BrowseColors.TextPrimary,
                    )
                    Text(
                        text = broadcast.channel.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium,
                        color = BrowseColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val eventChannels = displayBroadcasts.map { it.channel }
            if (eventChannels.isNotEmpty()) {
                StreamCheckBar(
                    state = channelChecks.barStateFor(eventChannels),
                    onStart = { channelChecks.onStart(eventChannels) },
                    onStop = channelChecks.onStop,
                    modifier = Modifier.fillMaxWidth(),
                    buttonMinHeight = SportsTouchTarget,
                )
            }
            displayBroadcasts.forEachIndexed { index, broadcast ->
                key(broadcast.channelIdentityKey()) {
                    PhoneChannelButton(
                        channel = broadcast.channel,
                        // The sheet's one filled primary is the first channel.
                        primary = index == 0,
                        checkBadge = channelChecks.badgeFor(broadcast.channel),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { onPlayBroadcast(broadcast) },
                    )
                }
            }
            Text(
                text = sportsDescriptionForPresentation(event.description)
                    .ifBlank { stringResource(R.string.epg_hero_no_program_description) },
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
            )
            val teams = event.provenance.teamMetadata?.value.orEmpty()
            if (teams.isNotEmpty()) {
                val details = teams.joinToString(" · ") { team ->
                    listOfNotNull(team.shortName?.takeIf(String::isNotBlank), team.country?.takeIf(String::isNotBlank))
                        .joinToString(" · ").ifBlank { team.team.name }
                }
                Text(
                    text = stringResource(R.string.live_sports_team_metadata, details),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                )
            }
            event.provenance.leagueMetadata?.value?.let { league ->
                val details = listOfNotNull(
                    league.country?.takeIf(String::isNotBlank),
                    league.season?.takeIf(String::isNotBlank),
                ).joinToString(" · ")
                if (details.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.live_sports_league_metadata, details),
                        style = MaterialTheme.typography.bodyMedium,
                        color = BrowseColors.TextSecondary,
                    )
                }
            }
            PhoneLoadSection(
                title = stringResource(R.string.live_sports_standings),
                actionLabel = stringResource(R.string.live_sports_standings_load),
                onAction = {
                    if (!standingsLoading) loadScope.launch {
                        standingsRequested = true
                        standingsLoading = true
                        standings = onLoadStandings(event)
                        standingsLoading = false
                    }
                },
            )
            when {
                standingsLoading -> PhoneStatusText(stringResource(R.string.live_sports_standings_loading))
                standingsRequested && standings == null ->
                    PhoneStatusText(stringResource(R.string.live_sports_standings_unavailable))
                standings != null -> PhoneStandingsContent(checkNotNull(standings))
            }
            if (event.provenance.sources.any { it is com.streamvault.domain.sports.provider.SportsSourceRef.Provider }) {
                PhoneLoadSection(
                    title = stringResource(R.string.live_sports_extra_details),
                    actionLabel = stringResource(R.string.live_sports_extra_details_load),
                    onAction = {
                        if (!extraDetailsLoading) loadScope.launch {
                            extraDetailsRequested = true
                            extraDetailsLoading = true
                            extraDetails = onLoadExtraDetails(event)
                            extraDetailsLoading = false
                        }
                    },
                )
                when {
                    extraDetailsLoading -> PhoneStatusText(stringResource(R.string.live_sports_extra_details_loading))
                    extraDetailsRequested && extraDetails == null ->
                        PhoneStatusText(stringResource(R.string.live_sports_extra_details_unavailable))
                    extraDetails != null -> PhoneExtraDetailsContent(checkNotNull(extraDetails))
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.live_sports_find_another_channel),
                onClick = onFindAnotherChannel,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
            )
            if (event.rememberedChannelKey != null) {
                PremiumDialogFooterButton(
                    label = stringResource(R.string.live_sports_forget_choice),
                    onClick = onForgetChoice,
                    modifier = Modifier.heightIn(min = SportsTouchTarget),
                )
            }
            TvTertiaryButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
            ) {
                Text(
                    text = stringResource(R.string.hidden_channels_dialog_close),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        },
    )
}

@Composable
private fun PhoneStatusText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = BrowseColors.TextSecondary,
    )
}

@Composable
private fun PhoneExtraDetailsContent(details: LoadedSportsEventExtraDetails) {
    val spacing = LocalAppSpacing.current
    val teamArtwork = details.teamArtwork.distinctBy(LoadedSportsTeamArtwork::teamName)
    if (teamArtwork.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            teamArtwork.forEach { item ->
                ChannelLogoBadge(
                    channelName = item.teamName,
                    logoUrl = item.artwork.uri.toString(),
                    modifier = Modifier.size(SportsArtworkSize),
                    shape = CircleShape,
                )
            }
        }
    }
    details.statistics?.let { result ->
        if (result.statistics.isNotEmpty()) {
            PhoneSubheading(stringResource(R.string.live_sports_statistics))
            result.statistics.forEach { statistic ->
                val label = statistic.label?.takeIf(String::isNotBlank) ?: statistic.key
                val value = statistic.value?.takeIf(String::isNotBlank) ?: return@forEach
                val teamName = statistic.competitor?.name?.takeIf(String::isNotBlank)
                Text(
                    text = listOfNotNull(teamName, label, value).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                )
            }
        }
    }
    details.lineups.forEach { lineup ->
        if (lineup.members.isNotEmpty()) {
            PhoneSubheading(
                lineup.team?.name?.takeIf(String::isNotBlank) ?: stringResource(R.string.live_sports_lineups),
            )
            lineup.members.forEach { member ->
                val detailsText = listOfNotNull(
                    member.position?.takeIf(String::isNotBlank),
                    member.shirtNumber?.takeIf(String::isNotBlank)?.let { "#$it" },
                    if (member.starter == true) stringResource(R.string.live_sports_lineup_starter) else null,
                ).joinToString(" · ")
                Text(
                    text = listOfNotNull(member.competitor.name, detailsText.takeIf(String::isNotBlank))
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BrowseColors.TextSecondary,
                )
            }
        }
    }
    val attribution = details.attribution
    PhoneAttributionLine(
        SportsAttributionCredit(
            sourceName = attribution?.sourceName ?: details.providerName,
            format = attribution?.format ?: ProviderAttributionFormat.SOURCE_NAME,
            sourceUrl = attribution?.sourceUrl,
            licenseUrl = attribution?.licenseUrl,
        ),
    )
}

@Composable
private fun PhoneStandingsContent(loaded: LoadedSportsStandings) {
    val standings = loaded.standings
    standings.season?.let { season ->
        Text(
            text = stringResource(R.string.live_sports_standings_season, season),
            style = MaterialTheme.typography.labelMedium,
            color = BrowseColors.TextSecondary,
        )
    }
    val groups = standings.groups
    if (groups.isEmpty()) {
        PhoneStatusText(stringResource(R.string.live_sports_standings_unavailable))
    } else {
        groups.forEach { group ->
            group.name?.takeIf(String::isNotBlank)?.let { name -> PhoneSubheading(name) }
            PhoneStandingsTable(group)
        }
    }
    PhoneAttributionLine(
        SportsAttributionCredit(
            sourceName = loaded.attribution?.sourceName ?: loaded.providerName,
            format = loaded.attribution?.format ?: ProviderAttributionFormat.SOURCE_NAME,
            sourceUrl = loaded.attribution?.sourceUrl,
            licenseUrl = loaded.attribution?.licenseUrl,
        ),
    )
}

/**
 * A standings table: rank and team stay pinned at the start; the other columns are one item of a horizontally
 * scrolling row, so they move together. Every row, in both parts, is 48dp tall so the two sides line up.
 */
@Composable
private fun PhoneStandingsTable(group: ProviderStandingGroup) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(end = FocusOverflowPadding)) {
            Row(
                modifier = Modifier.height(SportsStandingsRowHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PhoneTableCell(
                    text = stringResource(R.string.live_sports_standings_rank),
                    width = SportsStandingsRankWidth,
                    header = true,
                )
                PhoneTableCell(
                    text = stringResource(R.string.live_sports_standings_team),
                    width = SportsStandingsTeamWidth,
                    header = true,
                )
            }
            group.rows.forEachIndexed { index, row ->
                Row(
                    modifier = Modifier.height(SportsStandingsRowHeight),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PhoneTableCell(
                        text = row.rank?.toString() ?: (index + 1).toString(),
                        width = SportsStandingsRankWidth,
                        header = false,
                    )
                    PhoneTableCell(
                        text = row.competitor.name,
                        width = SportsStandingsTeamWidth,
                        header = false,
                        primaryInk = true,
                    )
                }
            }
        }
        FocusSafeLazyRow(modifier = Modifier.weight(1f)) {
            item(key = "standings-values") {
                Column {
                    Row(
                        modifier = Modifier.height(SportsStandingsRowHeight),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        group.columns.forEach { column ->
                            PhoneTableCell(
                                text = localizedTableColumn(column.key)
                                    ?: column.label?.takeIf(String::isNotBlank) ?: column.key,
                                width = SportsStandingsValueWidth,
                                header = true,
                            )
                        }
                    }
                    group.rows.forEach { row ->
                        Row(
                            modifier = Modifier.height(SportsStandingsRowHeight),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            group.columns.forEach { column ->
                                PhoneTableCell(
                                    text = row.values[column.key].orEmpty(),
                                    width = SportsStandingsValueWidth,
                                    header = false,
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
private fun PhoneTableCell(text: String, width: Dp, header: Boolean, primaryInk: Boolean = false) {
    Text(
        text = text,
        modifier = Modifier.width(width),
        style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
        fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal,
        color = if (primaryInk) BrowseColors.TextPrimary else BrowseColors.TextSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

// -- Manual channel picker sheet --------------------------------------------------------------------------------

@Composable
private fun PhoneManualChannelPickerSheet(
    event: SportsEvent,
    onDismiss: () -> Unit,
    onSearchChannels: suspend (SportsEvent, String) -> List<SportsBroadcast>,
    onUseForEvent: (SportsBroadcast) -> Unit,
) {
    var query by remember(event.id) { mutableStateOf("") }
    var results by remember(event.id) { mutableStateOf(emptyList<SportsBroadcast>()) }
    var isSearching by remember(event.id) { mutableStateOf(true) }
    LaunchedEffect(event.id, query) {
        isSearching = true
        delay(200)
        results = onSearchChannels(event, query)
        isSearching = false
    }
    PremiumDialog(
        title = stringResource(R.string.live_sports_find_another_channel),
        subtitle = event.title,
        onDismissRequest = onDismiss,
        content = {
            PhoneProviderCredits(event)
            SearchInput(
                value = query,
                onValueChange = { query = it },
                placeholder = stringResource(R.string.home_search_channels),
                modifier = Modifier.fillMaxWidth(),
            )
            when {
                isSearching -> PhoneStatusText(stringResource(R.string.home_loading_channels))
                results.isEmpty() -> PhoneStatusText(stringResource(R.string.live_sports_no_matching_channels))
                else -> results.forEach { broadcast ->
                    key(broadcast.channelIdentityKey()) {
                        PhoneChannelPickerRow(
                            broadcast = broadcast,
                            remembered = broadcast.channelIdentityKey() == event.rememberedChannelKey,
                            onClick = { onUseForEvent(broadcast) },
                        )
                    }
                }
            }
        },
        footer = {
            TvTertiaryButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
            ) {
                Text(
                    text = stringResource(R.string.hidden_channels_dialog_close),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        },
    )
}

/** A 56dp result row. The remembered channel carries a check and the "saved" label. */
@Composable
private fun PhoneChannelPickerRow(broadcast: SportsBroadcast, remembered: Boolean, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = phoneRowColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SportsRowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            ChannelLogoBadge(
                channelName = broadcast.channel.name,
                logoUrl = broadcast.channel.logoUrl,
                modifier = Modifier.size(SportsPickerLogoSize),
                textStyle = MaterialTheme.typography.labelMedium,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = broadcast.channel.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = BrowseColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.live_sports_use_for_event),
                    style = MaterialTheme.typography.labelMedium,
                    color = BrowseColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (remembered) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SportsChipIconSize))
                Text(
                    text = stringResource(R.string.badge_saved),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }
}

// -- League and inclusion sheets --------------------------------------------------------------------------------

@Composable
private fun PhoneLeagueSheet(
    leagues: List<PhoneLeagueOption>,
    selected: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    PremiumDialog(
        title = stringResource(R.string.live_sports_leagues),
        onDismissRequest = onDismiss,
        content = {
            PhoneChoiceRow(
                label = stringResource(R.string.live_sports_filter_all_leagues),
                selected = selected == null,
                onClick = { onSelect(null) },
            )
            leagues.forEach { league ->
                key(league.id) {
                    PhoneChoiceRow(
                        label = league.label,
                        selected = selected == league.id,
                        onClick = { onSelect(league.id) },
                    )
                }
            }
        },
        footer = {
            TvTertiaryButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
            ) {
                Text(
                    text = stringResource(R.string.hidden_channels_dialog_close),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        },
    )
}

/** A single-choice 56dp row: the chosen one shows a check and bold text as well as its fill. */
@Composable
private fun PhoneChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics {
            this.selected = selected
            role = Role.RadioButton
        },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceElevated,
            contentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
            focusedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceEmphasis,
            focusedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
            pressedContainerColor = if (selected) BrowseColors.SelectedContainer else BrowseColors.SurfaceEmphasis,
            pressedContentColor = if (selected) BrowseColors.OnSelectedContainer else BrowseColors.TextPrimary,
        ),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SportsRowMinHeight)
                .padding(horizontal = spacing.md, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            Box(Modifier.size(SportsRowIconSize), contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(SportsRowIconSize))
            }
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A 56dp include/exclude row. The check box shows state by its check mark, not by colour. */
@Composable
private fun PhoneInclusionRow(label: String, included: Boolean, onClick: () -> Unit) {
    val spacing = LocalAppSpacing.current
    TvClickableSurface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            role = Role.Checkbox
            toggleableState = if (included) ToggleableState.On else ToggleableState.Off
        },
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Control),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        colors = phoneRowColors(),
        border = selectableFocusBorder(BrowseShapes.Control),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SportsRowMinHeight)
                .padding(horizontal = spacing.sm, vertical = spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Checkbox(
                checked = included,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(
                    checkedColor = BrowseColors.Brand,
                    uncheckedColor = BrowseColors.TextSecondary,
                    checkmarkColor = BrowseColors.OnPrimary,
                ),
            )
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                color = BrowseColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PhoneInclusionsSheet(
    state: SportsHubUiState,
    onSport: (SportType, Boolean) -> Unit,
    onLeague: (String, Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var leagueQuery by remember { mutableStateOf("") }
    val localizedLeagueNames = sportsLeagueLabels()
    val leagues = (state.excludedLeagues.associateWith { it } + state.knownLeagues)
        .mapValues { (id, name) -> localizedLeagueNames[id] ?: name }.entries
        .filter { SportsTextNormalizer.normalize(it.value).contains(SportsTextNormalizer.normalize(leagueQuery)) }
        .sortedBy { it.value }
    PremiumDialog(
        title = stringResource(R.string.live_sports_inclusions),
        subtitle = stringResource(R.string.live_sports_inclusions_hint),
        onDismissRequest = onDismiss,
        content = {
            PhoneSubheading(stringResource(R.string.nav_sports))
            SportType.entries.filter { it != SportType.UNKNOWN }.forEach { sport ->
                key(sport.name) {
                    PhoneInclusionRow(
                        label = stringResource(sport.labelResource()),
                        included = sport.discoveryKey !in state.excludedSports,
                        onClick = { onSport(sport, sport.discoveryKey in state.excludedSports) },
                    )
                }
            }
            PhoneSubheading(stringResource(R.string.live_sports_leagues))
            SearchInput(
                value = leagueQuery,
                onValueChange = { leagueQuery = it },
                placeholder = stringResource(R.string.live_sports_search_leagues),
                modifier = Modifier.fillMaxWidth(),
            )
            leagues.forEach { league ->
                key(league.key) {
                    PhoneInclusionRow(
                        label = league.value,
                        included = league.key !in state.excludedLeagues,
                        onClick = { onLeague(league.key, league.key in state.excludedLeagues) },
                    )
                }
            }
        },
        footer = {
            PremiumDialogFooterButton(
                label = stringResource(R.string.hidden_categories_dialog_unhide_all),
                onClick = onReset,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
            )
            // The sheet's one filled primary.
            PremiumDialogFooterButton(
                label = stringResource(R.string.hidden_categories_dialog_close),
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
                emphasized = true,
            )
        },
    )
}

// -- Loading, empty and error states ----------------------------------------------------------------------------

@Composable
private fun PhoneSportsLoadingState() {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = SportsStateMinHeight),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = SportsStateMaxWidth).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(SportsStateIndicatorSize),
                color = BrowseColors.Brand,
                strokeWidth = SportsStateIndicatorStroke,
            )
            Text(
                text = stringResource(R.string.live_sports_loading),
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PhoneSportsEmptyState() {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = SportsStateMinHeight),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = SportsStateMaxWidth).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Icon(
                imageVector = Icons.Filled.EmojiEvents,
                contentDescription = null,
                tint = BrowseColors.TextSecondary,
                modifier = Modifier.size(SportsStateIconSize),
            )
            Text(
                text = stringResource(R.string.live_sports_empty_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = stringResource(R.string.live_sports_empty_message),
                style = MaterialTheme.typography.bodyMedium,
                color = BrowseColors.TextSecondary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun PhoneSportsErrorState(onRetry: () -> Unit) {
    val spacing = LocalAppSpacing.current
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = SportsStateMinHeight),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = SportsStateMaxWidth).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Text(
                text = stringResource(R.string.live_sports_error),
                style = MaterialTheme.typography.titleMedium,
                color = BrowseColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            // The only action on the screen in this state, so it is the filled primary.
            TvButton(
                onClick = onRetry,
                modifier = Modifier.heightIn(min = SportsTouchTarget),
                colors = browsePrimaryButtonColors(),
                contentPadding = PaddingValues(horizontal = spacing.lg, vertical = spacing.xs),
            ) {
                Text(
                    text = stringResource(R.string.live_sports_retry),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
