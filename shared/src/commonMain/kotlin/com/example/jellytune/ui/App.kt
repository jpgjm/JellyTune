package com.example.jellytune.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.savedstate.serialization.SavedStateConfiguration
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.example.jellytune.AppGraph
import com.example.jellytune.log.AppLog
import com.example.jellytune.ui.detail.DetailKind
import com.example.jellytune.ui.detail.DetailScreen
import com.example.jellytune.ui.detail.DetailViewModel
import com.example.jellytune.ui.home.HomeScreen
import com.example.jellytune.ui.home.HomeViewModel
import com.example.jellytune.ui.login.LoginScreen
import com.example.jellytune.ui.login.LoginViewModel
import com.example.jellytune.ui.logs.LogScreen
import com.example.jellytune.ui.logs.LogViewModel
import com.example.jellytune.ui.player.MiniPlayer
import com.example.jellytune.ui.player.NowPlayingScreen
import com.example.jellytune.ui.player.PlayerViewModel
import com.example.jellytune.ui.player.QueueScreen
import com.example.jellytune.ui.search.SearchScreen
import com.example.jellytune.ui.search.SearchViewModel
import com.example.jellytune.ui.settings.SettingsScreen
import com.example.jellytune.ui.settings.SettingsViewModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import okio.Path.Companion.toPath

private const val TAG = "Nav"

@Serializable data object HomeKey : NavKey
@Serializable data object SearchKey : NavKey
@Serializable data object SettingsKey : NavKey
@Serializable data object LogsKey : NavKey
@Serializable data object NowPlayingKey : NavKey
@Serializable data object QueueKey : NavKey
@Serializable data class DetailKey(val kind: DetailKind, val id: String, val name: String) : NavKey

/** Saving the back stack needs every key's serializer (no reflection on iOS). */
private val navConfig = SavedStateConfiguration {
    serializersModule = SerializersModule {
        polymorphic(NavKey::class) {
            subclass(HomeKey::class)
            subclass(SearchKey::class)
            subclass(SettingsKey::class)
            subclass(LogsKey::class)
            subclass(NowPlayingKey::class)
            subclass(QueueKey::class)
            subclass(DetailKey::class)
        }
    }
}

fun NavBackStack<NavKey>.open(key: NavKey) {
    if (lastOrNull() == key) return
    AppLog.d(TAG, "open $key")
    add(key)
}

/** The shared UI. Coil loads artwork through the app's Ktor client. Signed out: the sign-in screen (and its logs); signed in: the library. */
@OptIn(ExperimentalCoilApi::class)
@Composable
fun App(graph: AppGraph, hooks: UiHooks) {
    setSingletonImageLoaderFactory { ctx ->
        ImageLoader.Builder(ctx)
            .components { add(KtorNetworkFetcherFactory(graph.platform.http)) }
            .apply {
                graph.platform.imageCacheDir?.let { dir ->
                    AppLog.d("UI", "artwork disk cache: $dir")
                    // Builder defaults = Coil's default cache: 2 % of the disk, 10 MB to 250 MB (coil-core-jvm 3.7.0)
                    diskCache { DiskCache.Builder().directory(dir.toPath()).build() }
                }
            }
            .build()
    }
    AppTheme {
        Surface(Modifier.fillMaxSize()) {
            val session by graph.settings.session.collectAsStateWithLifecycle()
            if (session == null) SignedOut(graph) else SignedIn(graph, hooks)
        }
    }
}

@Composable
private fun SignedOut(graph: AppGraph) {
    val backStack = rememberNavBackStack(navConfig, HomeKey)
    NavDisplay(
        backStack = backStack,
        onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
        entryProvider = entryProvider {
            entry<HomeKey> { LoginScreen(viewModel { LoginViewModel(graph.auth, graph.settings) }, onOpenLogs = { backStack.open(LogsKey) }) }
            entry<LogsKey> { LogScreen(viewModel { LogViewModel() }, onBack = { backStack.removeAt(backStack.lastIndex) }) }
        },
    )
}

/**
 * Back (Android back, iOS edge swipe, Esc on desktop) reaches NavDisplay's onBack. Each entry has its own
 * ViewModelStore. The mini player is shown below every screen except Now Playing and the queue.
 */
@Composable
private fun SignedIn(graph: AppGraph, hooks: UiHooks) {
    val backStack = rememberNavBackStack(navConfig, HomeKey)
    val back: () -> Unit = {
        if (backStack.size > 1) {
            AppLog.d(TAG, "back from ${backStack.last()}")
            backStack.removeAt(backStack.lastIndex)
        }
    }
    val nav = remember(backStack) {
        object : LibraryNav {
            override fun openAlbum(id: String, name: String) = backStack.open(DetailKey(DetailKind.ALBUM, id, name))
            override fun openArtist(id: String, name: String) = backStack.open(DetailKey(DetailKind.ARTIST, id, name))
            override fun openGenre(id: String, name: String) = backStack.open(DetailKey(DetailKind.GENRE, id, name))
            override fun openFolder(id: String, name: String) = backStack.open(DetailKey(DetailKind.FOLDER, id, name))
            override fun openNowPlaying() = backStack.open(NowPlayingKey)
        }
    }
    val playerVm: PlayerViewModel = viewModel { PlayerViewModel(graph) }
    val before = hooks::beforeBackgroundWork
    val top = backStack.lastOrNull()
    val playing by playerVm.uiState.collectAsStateWithLifecycle()
    val showMini = top != NowPlayingKey && top != QueueKey && playing.player.current != null
    Column(Modifier.fillMaxSize()) {
        NavDisplay(
            backStack = backStack,
            onBack = back,
            // The mini player below takes the navigation bar inset, so the screens above don't pad for it again
            modifier = Modifier.weight(1f).then(if (showMini) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier),
            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
            entryProvider = entryProvider {
                entry<HomeKey> {
                    HomeScreen(viewModel { HomeViewModel(graph) }, graph, nav, { backStack.open(SearchKey) }, { backStack.open(SettingsKey) }, before)
                }
                entry<DetailKey> { key ->
                    DetailScreen(viewModel { DetailViewModel(graph, key.kind, key.id, key.name) }, graph, nav, back, before)
                }
                entry<SearchKey> { SearchScreen(viewModel { SearchViewModel(graph) }, graph, nav, back, before) }
                entry<SettingsKey> { SettingsScreen(viewModel { SettingsViewModel(graph) }, hooks, back, { backStack.open(LogsKey) }) }
                entry<LogsKey> { LogScreen(viewModel { LogViewModel() }, back) }
                entry<NowPlayingKey> {
                    NowPlayingScreen(
                        playerVm, back, { backStack.open(QueueKey) },
                        onOpenAlbum = { id, name -> nav.openAlbum(id, name) },
                        onOpenArtist = { id, name -> nav.openArtist(id, name) },
                        beforeBackgroundWork = before,
                    )
                }
                entry<QueueKey> { QueueScreen(playerVm, back) }
            },
        )
        if (showMini) MiniPlayer(playerVm, onOpen = { backStack.open(NowPlayingKey) })
    }
}
