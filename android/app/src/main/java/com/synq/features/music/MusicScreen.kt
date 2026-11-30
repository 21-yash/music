package com.synq.features.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.synq.RootViewModel
import com.synq.features.music.domain.model.AlbumRef
import com.synq.features.music.domain.model.PlaylistRef
import com.synq.ui.AppHeader
import com.synq.ui.components.SectionHeader
import com.synq.ui.motion.MotionTokens
import com.synq.ui.motion.pressable
import com.synq.ui.motion.shimmer
import com.synq.ui.rememberArtworkTint
import com.synq.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicScreen(
    navController: NavController,
    viewModel: MusicViewModel = hiltViewModel(),
    rootViewModel: RootViewModel = hiltViewModel(),
    onNavigateToSearch: () -> Unit = {},
    onNavigateToArtist: (String) -> Unit = {},
    onNavigateToPlaylist: (String) -> Unit = {},
    onNavigateToAlbum: (String) -> Unit = {},
    onNavigateToPopularArtists: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsState()
    val scrollState = rememberLazyListState()
    val context = LocalContext.current
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp

    val animatorScale = remember {
        try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        } catch (_: Exception) {
            1f
        }
    }

    val isSearchStuck by remember {
        derivedStateOf { scrollState.firstVisibleItemIndex > 0 }
    }
    val searchBorderAlpha by animateFloatAsState(
        targetValue = if (isSearchStuck) 1f else 0f,
        animationSpec = tween(150),
        label = "searchBorderAlpha"
    )
    val outlineVariantColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)

    var isTopPlaylistsExpanded by rememberSaveable { mutableStateOf(false) }

    val topPlaylistPairs = remember(uiState.homeData?.topPlaylists) {
        uiState.homeData?.topPlaylists?.chunked(2).orEmpty()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            state = scrollState,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
            contentPadding = PaddingValues(bottom = 240.dp),
        ) {
            // ─── 1. AppHeader (scrolls away with content) ───
            item(key = "app_header") {
                AppHeader(
                    title = "Discover Music",
                    subtitle = "Explore tracks, artists & playlists",
                    rootViewModel = rootViewModel,
                    navController = navController
                )
            }

            // ─── 2. Search Box (stickyHeader pinned to top, static layout) ───
            stickyHeader(key = "sticky_search") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .drawBehind {
                            if (searchBorderAlpha > 0f) {
                                drawLine(
                                    color = outlineVariantColor.copy(alpha = outlineVariantColor.alpha * searchBorderAlpha),
                                    start = Offset(0f, size.height),
                                    end = Offset(size.width, size.height),
                                    strokeWidth = 1.dp.toPx()
                                )
                            }
                        }
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .pressable(
                                onClick = onNavigateToSearch,
                                pressedScale = MotionTokens.CardPressScale
                            )
                            .clip(MaterialTheme.shapes.large)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                shape = MaterialTheme.shapes.large
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "Search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Search JioSaavn or YouTube...",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            // ─── Skeletons when loading with no cached data ───
            if (uiState.isLoading && uiState.homeData == null) {
                item(key = "skel_featured") {
                    SectionHeader(
                        title = "Featured Releases",
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 16.dp,
                            bottom = Spacing.headerToContent
                        )
                    )
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 20.dp)
                            .width(minOf(300.dp, screenWidth - 60.dp))
                            .height(150.dp)
                            .clip(MaterialTheme.shapes.large)
                            .shimmer(MaterialTheme.shapes.large)
                    )
                }
                item(key = "skel_playlists") {
                    SectionHeader(
                        title = "Top Playlists",
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = Spacing.sectionGap,
                            bottom = Spacing.headerToContent
                        )
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .clip(MaterialTheme.shapes.small)
                                .shimmer(MaterialTheme.shapes.small)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                                .clip(MaterialTheme.shapes.small)
                                .shimmer(MaterialTheme.shapes.small)
                        )
                    }
                }
            }

            // ─── 4. Featured Releases (Hero Carousel with Artwork Tint & Parallax) ───
            val featured = uiState.homeData?.featuredReleases
            if (!featured.isNullOrEmpty()) {
                item(key = "featured_section") {
                    SectionHeader(
                        title = "Featured Releases",
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 16.dp,
                            bottom = Spacing.headerToContent
                        )
                    )
                    FeaturedHeroCarousel(
                        albums = featured,
                        cardWidth = minOf(300.dp, screenWidth - 60.dp),
                        animatorScale = animatorScale,
                        onAlbumClick = onNavigateToAlbum
                    )
                }
            } else if (!uiState.isLoading && uiState.homeError != null && uiState.homeData == null) {
                // ─── Error State: replaces all content sections ───
                item(key = "error_state") {
                    MusicErrorState(
                        errorType = uiState.homeErrorType ?: uiState.errorType ?: MusicErrorType.SERVER,
                        onRetry = { viewModel.loadData(forceRefresh = true) }
                    )
                }
            }

            // ─── 5. Top Playlists (2-Column Compact Grid, chunked(2), 5x2 or 10x2) ───
            val topPlaylists = uiState.homeData?.topPlaylists
            if (!topPlaylists.isNullOrEmpty()) {
                item(key = "top_playlists_header") {
                    SectionHeader(
                        title = "Top Playlists",
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = Spacing.sectionGap,
                            bottom = Spacing.headerToContent
                        )
                    )
                }
                val basePairs = topPlaylistPairs.take(5)
                itemsIndexed(basePairs, key = { index, pair ->
                    "pair_${pair.joinToString("_") { it.id }}_$index"
                }) { _, pair ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CompactPlaylistTile(
                            title = pair[0].title,
                            imageUrl = pair[0].imageUrl ?: "",
                            onClick = { onNavigateToPlaylist(pair[0].id) },
                            modifier = Modifier
                                .weight(1f)
                                .animateItem()
                        )
                        if (pair.size > 1) {
                            CompactPlaylistTile(
                                title = pair[1].title,
                                imageUrl = pair[1].imageUrl ?: "",
                                onClick = { onNavigateToPlaylist(pair[1].id) },
                                modifier = Modifier
                                    .weight(1f)
                                    .animateItem()
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
                if (topPlaylistPairs.size > 5) {
                    item(key = "top_playlists_drawer") {
                        val extraPairs = topPlaylistPairs.drop(5).take(5)
                        AnimatedVisibility(
                            visible = isTopPlaylistsExpanded,
                            enter = expandVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                expandFrom = Alignment.Top
                            ) + slideInVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                initialOffsetY = { -it / 2 }
                            ) + fadeIn(animationSpec = tween(200)),
                            exit = shrinkVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                shrinkTowards = Alignment.Top
                            ) + slideOutVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                ),
                                targetOffsetY = { -it / 2 }
                            ) + fadeOut(animationSpec = tween(150))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clipToBounds()
                            ) {
                                extraPairs.forEach { pair ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CompactPlaylistTile(
                                            title = pair[0].title,
                                            imageUrl = pair[0].imageUrl ?: "",
                                            onClick = { onNavigateToPlaylist(pair[0].id) },
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (pair.size > 1) {
                                            CompactPlaylistTile(
                                                title = pair[1].title,
                                                imageUrl = pair[1].imageUrl ?: "",
                                                onClick = { onNavigateToPlaylist(pair[1].id) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        } else {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item(key = "top_playlists_toggle") {
                        val actionColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) PinkPrimary else PinkDeep
                        val arrowRotation by animateFloatAsState(
                            targetValue = if (isTopPlaylistsExpanded) 180f else 0f,
                            animationSpec = tween(250),
                            label = "arrowRotation"
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp, bottom = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .pressable(
                                        onClick = { isTopPlaylistsExpanded = !isTopPlaylistsExpanded },
                                        pressedScale = MotionTokens.ButtonPressScale
                                    )
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = if (isTopPlaylistsExpanded) "See less" else "See more",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = actionColor,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = actionColor,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .graphicsLayer { rotationZ = arrowRotation }
                                )
                            }
                        }
                    }
                }
            }

            // ─── 6. Popular Artists (80dp Avatars with Faint Pink Ring) ───
            val popularArtists = uiState.homeData?.popularArtists
            if (!popularArtists.isNullOrEmpty()) {
                item(key = "popular_artists_section") {
                    SectionHeader(
                        title = "Popular Artists",
                        actionText = if (popularArtists.size > 8) "See all" else null,
                        onActionClick = onNavigateToPopularArtists,
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = Spacing.sectionGap,
                            bottom = Spacing.headerToContent
                        )
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val initialArtists = popularArtists.take(10)
                        itemsIndexed(initialArtists, key = { index, it -> "${it.id}_$index" }) { _, artist ->
                            ArtistAvatarItem(
                                name = artist.name,
                                imageUrl = artist.imageUrl,
                                onClick = { onNavigateToArtist(artist.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }

            // ─── 7. Best Of ───
            val bestOfList = uiState.homeData?.bestOf
            if (!bestOfList.isNullOrEmpty()) {
                item(key = "best_of_section") {
                    SectionHeader(
                        title = "Best Of",
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = Spacing.sectionGap,
                            bottom = Spacing.headerToContent
                        )
                    )

                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(bestOfList, key = { index, it -> "${it.id}_$index" }) { _, playlist ->
                            SquareCard(
                                title = playlist.title,
                                imageUrl = playlist.imageUrl ?: "",
                                onClick = { onNavigateToPlaylist(playlist.id) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// Featured Hero Carousel with Snap, Artwork Tint & Parallax
// ─────────────────────────────────────────────────────────────

@Composable
private fun FeaturedHeroCarousel(
    albums: List<AlbumRef>,
    cardWidth: androidx.compose.ui.unit.Dp,
    animatorScale: Float,
    onAlbumClick: (String) -> Unit
) {
    val carouselState = rememberLazyListState()
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = carouselState)
    var hasPlayedEntrance by rememberSaveable { mutableStateOf(false) }

    LazyRow(
        state = carouselState,
        flingBehavior = flingBehavior,
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(albums.size, key = { index -> "${albums[index].id}_$index" }) { index ->
            val album = albums[index]
            HeroAlbumCard(
                album = album,
                cardWidth = cardWidth,
                index = index,
                hasPlayedEntrance = hasPlayedEntrance,
                onEntrancePlayed = { hasPlayedEntrance = true },
                carouselState = carouselState,
                animatorScale = animatorScale,
                onClick = { onAlbumClick(album.id) }
            )
        }
    }
}

@Composable
private fun HeroAlbumCard(
    album: AlbumRef,
    cardWidth: androidx.compose.ui.unit.Dp,
    index: Int,
    hasPlayedEntrance: Boolean,
    onEntrancePlayed: () -> Unit,
    carouselState: androidx.compose.foundation.lazy.LazyListState,
    animatorScale: Float,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val imageRequest = remember(album.imageUrl) {
        ImageRequest.Builder(context)
            .data(album.imageUrl)
            .crossfade(true)
            .crossfade(200)
            .build()
    }

    // Dynamic Artwork Tint (blended with surfaceContainerLow for readability)
    val baseSurface = MaterialTheme.colorScheme.surfaceContainerLow
    val rawTint by rememberArtworkTint(album.imageUrl)
    val blendedTint = remember(rawTint, baseSurface) {
        rawTint.copy(alpha = 0.32f).compositeOver(baseSurface)
    }
    val cardGradient = remember(blendedTint, baseSurface) {
        Brush.horizontalGradient(listOf(blendedTint, baseSurface))
    }

    // Entrance Motion: Fade + 12dp slide, 60ms stagger, 220ms duration (first-time only)
    val entranceAlpha = remember { Animatable(if (hasPlayedEntrance || animatorScale == 0f) 1f else 0f) }
    val entranceSlideY = remember { Animatable(if (hasPlayedEntrance || animatorScale == 0f) 0f else 12f) }

    LaunchedEffect(Unit) {
        if (!hasPlayedEntrance && animatorScale > 0f) {
            delay(index * 60L)
            launch {
                entranceAlpha.animateTo(1f, animationSpec = tween(220, easing = LinearOutSlowInEasing))
            }
            launch {
                entranceSlideY.animateTo(0f, animationSpec = tween(220, easing = FastOutSlowInEasing))
            }
            if (index == 0) {
                onEntrancePlayed()
            }
        }
    }

    Box(
        modifier = Modifier
            .pressable(
                onClick = onClick,
                pressedScale = 0.98f
            )
            .graphicsLayer {
                alpha = entranceAlpha.value
                translationY = entranceSlideY.value.dp.toPx()
            }
            .width(cardWidth)
            .height(150.dp)
            .clip(MaterialTheme.shapes.large)
            .background(cardGradient)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Column: NEW pill at top, Title + Subtitle at bottom
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // NEW pill (uppercase, white 11sp SemiBold, letterSpacing 0.4sp)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(PinkPrimary)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "NEW",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.4.sp
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = album.title,
                        // 18sp SemiBold: MaterialTheme.typography.titleLarge is 22sp, copying with 18sp SemiBold matches hero card hierarchy without overflowing 2 lines
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 22.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Album",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Right: 118dp square cover with soft shadow and scroll parallax
            Box(
                modifier = Modifier
                    .graphicsLayer {
                        // Hero cover parallax: shift cover horizontally by at most 16dp relative to card
                        if (animatorScale > 0f && carouselState.layoutInfo.viewportSize.width > 0) {
                            val itemInfo = carouselState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
                            if (itemInfo != null) {
                                val itemCenter = itemInfo.offset + itemInfo.size / 2f
                                val viewportCenter = carouselState.layoutInfo.viewportSize.width / 2f
                                val fraction = ((itemCenter - viewportCenter) / (carouselState.layoutInfo.viewportSize.width / 2f)).coerceIn(-1f, 1f)
                                translationX = -fraction * 16.dp.toPx()
                            }
                        }
                    }
                    .size(118.dp)
                    .shadow(
                        elevation = 6.dp,
                        shape = MaterialTheme.shapes.medium,
                        spotColor = Color.Black.copy(alpha = 0.35f)
                    )
                    .clip(MaterialTheme.shapes.medium)
            ) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = album.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────
// Compact Playlist Tile (52dp tall, flush cover, 2-column grid item)
// ─────────────────────────────────────────────────────────────

@Composable
private fun CompactPlaylistTile(
    title: String,
    imageUrl: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageRequest = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(true)
            .crossfade(200)
            .build()
    }

    Row(
        modifier = modifier
            .pressable(
                onClick = onClick,
                pressedScale = 0.97f
            )
            .height(52.dp)
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 17.sp
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp)
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Popular Artists: Plain 80dp circular avatar (no ring/border)
// ─────────────────────────────────────────────────────────────

@Composable
private fun ArtistAvatarItem(
    name: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageRequest = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(true)
            .crossfade(200)
            .build()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(88.dp)
            .pressable(
                onClick = onClick,
                pressedScale = 0.96f
            )
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(88.dp)
                .clip(CircleShape)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Best Of SquareCard (128dp square, typography matches RecentSongTile)
// ─────────────────────────────────────────────────────────────

@Composable
private fun SquareCard(
    title: String,
    imageUrl: String,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val imageRequest = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(true)
            .crossfade(200)
            .build()
    }
    Column(
        modifier = modifier
            .pressable(
                onClick = onClick,
                pressedScale = MotionTokens.TilePressScale
            )
            .width(128.dp)
    ) {
        Box(
            modifier = Modifier
                .size(128.dp)
                .clip(MaterialTheme.shapes.medium)
        ) {
            AsyncImage(
                model = imageRequest,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .height(40.dp)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 2
            )
        }
    }
}


// ─────────────────────────────────────────────────────────────
// Error State: No internet / API down with Retry
// ─────────────────────────────────────────────────────────────

@Composable
private fun MusicErrorState(
    errorType: MusicErrorType,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val icon = if (errorType == MusicErrorType.NETWORK)
        Icons.Outlined.CloudOff else Icons.Outlined.ErrorOutline
    val title = if (errorType == MusicErrorType.NETWORK)
        "No internet connection" else "Music API is down"
    val subtitle = if (errorType == MusicErrorType.NETWORK)
        "Check your internet connection and try again"
    else
        "We couldn't load music right now. Please try again"

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .pressable(
                    onClick = onRetry,
                    pressedScale = MotionTokens.ButtonPressScale
                )
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Refresh,
                contentDescription = null,
                tint = PinkPrimary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "Retry",
                style = MaterialTheme.typography.labelLarge.copy(
                    color = PinkPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            )
        }
    }
}
