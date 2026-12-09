package com.streamvault.feature.catalog.presentation.components

import com.streamvault.core.ui.design.ActiveRowTarget
import com.streamvault.core.ui.design.FocusSafeLazyColumn
import com.streamvault.core.ui.design.enterOnActiveItem
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import com.streamvault.core.ui.design.browsePrimaryButtonColors
import com.streamvault.core.ui.design.BrowseShapes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamvault.core.ui.device.rememberIsTelevisionDevice
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.streamvault.core.ui.components.SearchInput
import com.streamvault.core.ui.image.rememberCrossfadeImageModel
import com.streamvault.core.ui.design.BrowseColors as AppColors
import com.streamvault.core.ui.design.BrowseFocusSpec as FocusSpec
import com.streamvault.core.ui.design.LocalAppSpacing
import com.streamvault.core.ui.interaction.TvClickableSurface
import com.streamvault.core.ui.interaction.TvButton
import com.streamvault.core.ui.interaction.TvIconButton
import com.streamvault.core.ui.components.shell.ContentMetadataStrip

@Composable
fun CatalogBrowseScaffold(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    railContent: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val spacing = LocalAppSpacing.current
    Column(modifier = modifier.fillMaxSize()) {
        if (header != null) {
            Column(modifier = Modifier.fillMaxWidth()) { header() }
        }
        BoxWithConstraints(modifier = Modifier.weight(1f)) {
            val isTelevisionDevice = rememberIsTelevisionDevice()
            val useStackedLayout = !isTelevisionDevice && maxWidth < 900.dp
            if (useStackedLayout) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(spacing.md)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                        railContent()
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        verticalArrangement = Arrangement.spacedBy(spacing.lg)
                    ) {
                        content()
                    }
                }
            } else {
                Row(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .width(312.dp)
                            .fillMaxHeight()
                    ) {
                        railContent()
                    }
                    Spacer(modifier = Modifier.width(spacing.lg))
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(spacing.lg)
                    ) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
fun CategoryRailPanel(
    title: String,
    searchValue: String,
    onSearchValueChange: (String) -> Unit,
    searchPlaceholder: String,
    modifier: Modifier = Modifier,
    searchFocusRequester: FocusRequester = FocusRequester(),
    headerContent: (@Composable ColumnScope.() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(bottom = 16.dp),
    listState: LazyListState = rememberLazyListState(),
    // The active category: entering the rail lands on it, else on the last focused item (focus landing rule).
    activeItem: ActiveRowTarget? = null,
    content: LazyListScope.() -> Unit
) {
    val spacing = LocalAppSpacing.current
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = BrowseShapes.Panel,
        colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = AppColors.SurfaceElevated),
        border = Border(BorderStroke(1.dp, AppColors.Outline), shape = BrowseShapes.Panel)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .enterOnActiveItem(activeItem)
                // The route is a group property: without a group the search field above the list wins the entry.
                .focusGroup()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            AppColors.SurfaceElevated,
                            AppColors.Surface
                        )
                    )
                )
                .padding(horizontal = spacing.md, vertical = spacing.md)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = AppColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(spacing.sm))
            SearchInput(
                value = searchValue,
                onValueChange = onSearchValueChange,
                placeholder = searchPlaceholder,
                focusRequester = searchFocusRequester
            )
            if (headerContent != null) {
                Spacer(modifier = Modifier.height(spacing.sm))
                headerContent()
            }
            Spacer(modifier = Modifier.height(spacing.sm))
            FocusSafeLazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = contentPadding,
                content = content
            )
        }
    }
}

@Composable
fun BrowseSearchLaunchCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Panel),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.SurfaceElevated,
            focusedContainerColor = AppColors.SurfaceEmphasis
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = BrowseShapes.Panel
            )
        )
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = AppColors.TextPrimary
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = AppColors.TextSecondary
            )
        }
    }
}

@Composable
fun BrowseHeroPanel(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    imageUrl: String? = null,
    metadata: List<String> = emptyList(),
    actionLabel: String
) {
    TvClickableSurface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(240.dp),
        shape = ClickableSurfaceDefaults.shape(BrowseShapes.Hero),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AppColors.SurfaceElevated,
            focusedContainerColor = AppColors.SurfaceEmphasis
        ),
        border = ClickableSurfaceDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(FocusSpec.BorderWidth, AppColors.Focus),
                shape = BrowseShapes.Hero
            )
        )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Gradient fallback always visible; covered by AsyncImage on successful load
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                AppColors.Canvas,
                                AppColors.CanvasElevated,
                                AppColors.SurfaceEmphasis
                            )
                        )
                    )
            )
            if (!imageUrl.isNullOrBlank()) {
                AsyncImage(
                    model = rememberCrossfadeImageModel(imageUrl),
                    contentDescription = title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                AppColors.HeroTop,
                                Color.Transparent,
                                AppColors.HeroBottom
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                eyebrow?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = AppColors.BrandStrong
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.displaySmall,
                    color = AppColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = AppColors.TextSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (metadata.isNotEmpty()) {
                    ContentMetadataStrip(values = metadata)
                }
                TvButton(
                    onClick = onClick,
                    colors = browsePrimaryButtonColors()
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

