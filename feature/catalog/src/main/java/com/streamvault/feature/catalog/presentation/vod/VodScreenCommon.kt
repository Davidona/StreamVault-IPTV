package com.streamvault.feature.catalog.presentation.vod

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.streamvault.feature.catalog.R
import com.streamvault.feature.catalog.parentalPinRejectedMessage
import com.streamvault.domain.usecase.ParentalPinRejection
import com.streamvault.domain.trakt.TraktDiscoveryCategory
import com.streamvault.domain.trakt.TraktDiscoveryKind
import com.streamvault.domain.trakt.TraktDiscoveryMedia
import com.streamvault.core.ui.components.dialogs.PinDialog
import com.streamvault.core.ui.localization.providerCategoryName
import kotlinx.coroutines.launch

/**
 * Display text for a browse category. Reserved keys get a localized label; provider and
 * user categories show [label] (their own name), with the sync placeholder "Category <id>" localized.
 */
@Composable
fun vodCategoryDisplayName(key: VodCategoryKey, label: String?): String =
    when (key) {
        VodBrowseDefaults.FAVORITES_CATEGORY ->
            "★ " + stringResource(R.string.library_filter_option_favorites)
        VodBrowseDefaults.UNCATEGORIZED_CATEGORY -> stringResource(R.string.vod_category_uncategorized)
        else -> label?.let { providerCategoryName(it) } ?: ""
    }

/**
 * Non-composable display-name lookup for lists built inside `remember`. Reserved keys use
 * their localized label; categories use their own name, so two categories that share a
 * name show the same text (their keys keep them apart).
 */
@Composable
fun rememberVodCategoryNamer(
    snapshotLabels: Map<VodCategoryKey, String>,
    providerCategories: List<com.streamvault.domain.model.Category>,
    customCategories: List<com.streamvault.domain.model.Category>
): (VodCategoryKey) -> String {
    val favoritesLabel = vodCategoryDisplayName(VodBrowseDefaults.FAVORITES_CATEGORY, null)
    val uncategorizedLabel = vodCategoryDisplayName(VodBrowseDefaults.UNCATEGORIZED_CATEGORY, null)
    val resources = LocalContext.current.resources
    return remember(favoritesLabel, uncategorizedLabel, resources, snapshotLabels, providerCategories, customCategories) {
        { key ->
            when (key) {
                VodBrowseDefaults.FAVORITES_CATEGORY -> favoritesLabel
                VodBrowseDefaults.UNCATEGORIZED_CATEGORY -> uncategorizedLabel
                else -> vodCategoryLabel(key, snapshotLabels, providerCategories, customCategories)
                    ?.let { providerCategoryName(resources, it) }
                    .orEmpty()
            }
        }
    }
}

object VodBrowseDefaults {
    val FAVORITES_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}favorites")
    val UNCATEGORIZED_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}uncategorized")
    const val FAVORITES_SENTINEL_ID = -999L
    val TRAKT_WATCHLIST_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_watchlist")
    val TRAKT_TRENDING_MOVIES_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_trending_movies")
    val TRAKT_POPULAR_MOVIES_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_popular_movies")
    val TRAKT_TRENDING_SERIES_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_trending_series")
    val TRAKT_POPULAR_SERIES_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}trakt_popular_series")
    val TRAKT_TRENDING_MOVIES = TraktDiscoveryCategory(TraktDiscoveryMedia.MOVIE, TraktDiscoveryKind.TRENDING)
    val TRAKT_POPULAR_MOVIES = TraktDiscoveryCategory(TraktDiscoveryMedia.MOVIE, TraktDiscoveryKind.POPULAR)
    val TRAKT_TRENDING_SERIES = TraktDiscoveryCategory(TraktDiscoveryMedia.SHOW, TraktDiscoveryKind.TRENDING)
    val TRAKT_POPULAR_SERIES = TraktDiscoveryCategory(TraktDiscoveryMedia.SHOW, TraktDiscoveryKind.POPULAR)
    val FULL_LIBRARY_CATEGORY = VodCategoryKey("${VodCategoryKey.RESERVED_PREFIX}full_library")
    private const val TRAKT_LIST_PREFIX = "${VodCategoryKey.RESERVED_PREFIX}trakt_list:"

    /** Dynamic key for one of the connected account's Trakt custom lists. */
    fun traktListCategory(listId: Long): VodCategoryKey = VodCategoryKey("$TRAKT_LIST_PREFIX$listId")

    /** List id of a [traktListCategory] key, null for every other key or a malformed id. */
    fun traktListId(key: VodCategoryKey?): Long? = key?.value
        ?.takeIf { it.startsWith(TRAKT_LIST_PREFIX) }
        ?.removePrefix(TRAKT_LIST_PREFIX)
        ?.toLongOrNull()
        ?.takeIf { it > 0L }

    const val PREVIEW_ROW_LIMIT = 18
    const val SELECTED_CATEGORY_PAGE_SIZE = 60

    fun traktDiscoveryCategory(categoryKey: VodCategoryKey?): TraktDiscoveryCategory? = when (categoryKey) {
        TRAKT_TRENDING_MOVIES_CATEGORY -> TRAKT_TRENDING_MOVIES
        TRAKT_POPULAR_MOVIES_CATEGORY -> TRAKT_POPULAR_MOVIES
        TRAKT_TRENDING_SERIES_CATEGORY -> TRAKT_TRENDING_SERIES
        TRAKT_POPULAR_SERIES_CATEGORY -> TRAKT_POPULAR_SERIES
        else -> null
    }
}

@Composable
fun HandleVodUserMessage(
    userMessage: String?,
    snackbarHostState: SnackbarHostState,
    onShown: () -> Unit
) {
    LaunchedEffect(userMessage) {
        userMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            onShown()
        }
    }
}

/**
 * For screens that open titles from many places: the returned function runs `action` at once, or after the PIN
 * when `requiresPin` says so. A dismissed or wrong PIN runs nothing.
 */
@Composable
fun rememberVodPinGate(
    incorrectPinMessage: String,
    verifyPin: suspend (String) -> Boolean,
    explainRejectedPin: suspend () -> ParentalPinRejection
): (requiresPin: suspend () -> Boolean, action: () -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var pinError by remember { mutableStateOf<String?>(null) }
    ProtectedVodPinDialog(
        visible = pendingAction != null,
        error = pinError,
        incorrectPinMessage = incorrectPinMessage,
        onDismissRequest = {
            pendingAction = null
            pinError = null
        },
        onVerified = {
            val action = pendingAction
            pendingAction = null
            pinError = null
            action?.invoke()
        },
        onErrorChange = { pinError = it },
        verifyPin = verifyPin,
        explainRejectedPin = explainRejectedPin
    )
    return { requiresPin, action ->
        scope.launch {
            if (requiresPin()) {
                pinError = null
                pendingAction = action
            } else {
                action()
            }
        }
    }
}

@Composable
fun ProtectedVodPinDialog(
    visible: Boolean,
    error: String?,
    incorrectPinMessage: String,
    onDismissRequest: () -> Unit,
    onVerified: () -> Unit,
    onErrorChange: (String?) -> Unit,
    verifyPin: suspend (String) -> Boolean,
    explainRejectedPin: suspend () -> ParentalPinRejection
) {
    if (!visible) return

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    PinDialog(
        title = stringResource(R.string.pin_dialog_title),
        cancelLabel = stringResource(R.string.pin_dialog_cancel),
        onDismissRequest = onDismissRequest,
        onPinEntered = { pin ->
            scope.launch {
                if (verifyPin(pin)) {
                    onErrorChange(null)
                    onVerified()
                } else {
                    onErrorChange(
                        parentalPinRejectedMessage(context, explainRejectedPin(), incorrectPinMessage)
                    )
                }
            }
        },
        error = error
    )
}

