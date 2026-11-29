package com.synq.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SportsCricket
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SportsCricket
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Sealed class representing all screens in the app.
 *
 * Each top-level tab has a [route], display [label], and both
 * filled/outlined icon variants (Material 3 convention: filled = selected,
 * outlined = unselected).
 */
sealed class Screen(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    data object Home : Screen(
        route = "home",
        label = "Home",
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home,
    )

    data object Music : Screen(
        route = "music",
        label = "Music",
        selectedIcon = Icons.Filled.MusicNote,
        unselectedIcon = Icons.Outlined.MusicNote,
    )

    data object Sports : Screen(
        route = "sports",
        label = "Sports",
        selectedIcon = Icons.Filled.SportsCricket,
        unselectedIcon = Icons.Outlined.SportsCricket,
    )

    data object Search : Screen(
        route = "search",
        label = "Search",
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search,
    )

    data object Library : Screen(
        route = "library",
        label = "Library",
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    )

    data object Profile : Screen(
        route = "profile",
        label = "Profile",
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
    )

    data object Auth : Screen(
        route = "auth",
        label = "Account",
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
    )

    data class MatchDetails(val matchId: String = "{matchId}") : Screen(
        route = "sports/match/$matchId",
        label = "Match Details",
        selectedIcon = Icons.Filled.SportsCricket,
        unselectedIcon = Icons.Outlined.SportsCricket,
    ) {
        fun createRoute(id: String) = "sports/match/$id"
    }

    data class HighlightPlayer(
        val matchId: String = "{matchId}",
        val highlightId: String = "{highlightId}"
    ) : Screen(
        route = "sports/match/{matchId}/highlights/{highlightId}",
        label = "Highlight Player",
        selectedIcon = Icons.Filled.SportsCricket,
        unselectedIcon = Icons.Outlined.SportsCricket,
    ) {
        fun createRoute(matchId: String, highlightId: String) =
            "sports/match/${android.net.Uri.encode(matchId)}/highlights/${android.net.Uri.encode(highlightId)}"
    }

    data class Artist(val artistId: String = "{artistId}") : Screen(
        route = "music/artist/$artistId",
        label = "Artist",
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
    ) {
        fun createRoute(id: String) = "music/artist/${android.net.Uri.encode(id)}"
    }

    data class Playlist(val playlistId: String = "{playlistId}") : Screen(
        route = "music/playlist/$playlistId",
        label = "Playlist",
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    ) {
        fun createRoute(id: String) = "music/playlist/${android.net.Uri.encode(id)}"
    }

    data class Album(val albumId: String = "{albumId}") : Screen(
        route = "music/album/$albumId",
        label = "Album",
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    ) {
        fun createRoute(id: String) = "music/album/${android.net.Uri.encode(id)}"
    }

    data object AllPlaylists : Screen(
        route = "music/playlists",
        label = "All Playlists",
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    )

    data class SongDetails(val songId: String = "{songId}") : Screen(
        route = "music/song/{songId}?provider={provider}",
        label = "Song Details",
        selectedIcon = Icons.Filled.MusicNote,
        unselectedIcon = Icons.Outlined.MusicNote,
    ) {
        fun createRoute(id: String, provider: String? = null): String {
            val encodedId = android.net.Uri.encode(id)
            return if (!provider.isNullOrBlank()) {
                "music/song/$encodedId?provider=${android.net.Uri.encode(provider)}"
            } else {
                "music/song/$encodedId"
            }
        }
    }

    data object ListeningHistory : Screen(
        route = "music/history",
        label = "Listening History",
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    )

    data object Jam : Screen(
        route = "music/jam?roomCode={roomCode}",
        label = "Jam Session",
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    ) {
        fun createRoute(roomCode: String? = null): String {
            return if (!roomCode.isNullOrBlank()) {
                "music/jam?roomCode=${android.net.Uri.encode(roomCode)}"
            } else {
                "music/jam"
            }
        }
    }

    data object PopularArtists : Screen(
        route = "music/popular_artists",
        label = "Popular Artists",
        selectedIcon = Icons.Filled.Person,
        unselectedIcon = Icons.Outlined.Person,
    )

    companion object {
        /** Ordered list of bottom navigation tabs. */
        val bottomNavItems = listOf(Home, Music, Sports, Library, Profile)

        fun bottomNavItems(isSportsEnabled: Boolean): List<Screen> =
            listOf(Home, Music, if (isSportsEnabled) Sports else Search, Library, Profile)
    }
}

