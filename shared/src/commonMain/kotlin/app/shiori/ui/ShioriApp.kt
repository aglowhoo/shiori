package app.shiori.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.read
import app.shiori.AppContainer
import app.shiori.model.ThemeMode

/** 一覧のサムネイルが、そのまま詳細画面の画像へ広がるようにつなぐ */
@OptIn(ExperimentalSharedTransitionApi::class)
class CoverTransition(
    private val shared: SharedTransitionScope,
    private val visibility: AnimatedVisibilityScope,
) {
    /**
     * 大きさを決める修飾より後に付ける。前に付けると、動き出した瞬間に行き先の縦横比へ飛んでしまう。
     * @param cut 落ち着いたときに左上で落としている角。動いている間は、相手の画面の形との間をつなぐ
     */
    @Composable
    fun modifier(bookmarkId: String, cut: Dp): Modifier = with(shared) {
        val content = rememberSharedContentState("cover-$bookmarkId")
        val settled = visibility.transition.animateFloat { if (it == EnterExitState.Visible) 1f else 0f }
        Modifier.sharedElement(content, visibility).graphicsLayer {
            val away = if (content.isMatchFound) (1f - settled.value).coerceIn(0f, 1f) else 0f
            clip = true
            shape = CutCornerCover(lerp(cut, if (cut == 0.dp) CornerCut else 0.dp, away))
        }
    }
}

// 戻るときは、前の画面を消してから一覧を出す。ジェスチャーの途中で止めても、2つの画面の文字が重ならない
private val disappearFirst = fadeOut(tween(90))
private val appearBehind = fadeIn(tween(150, delayMillis = 70))

@Composable
fun ShioriApp(container: AppContainer) {
    val theme by container.settings.theme.collectAsStateWithLifecycle(ThemeMode.System)
    ShioriTheme(theme) { ShioriScreens(container, theme) }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ShioriScreens(container: AppContainer, theme: ThemeMode) {
    val vm = viewModel { ShioriViewModel(container.repository, container.settings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val merged by vm.merged.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    // 前に出るたびに、ほかの端末で変わったものを取りに行く
    LifecycleResumeEffect(container.sync) {
        container.sync.onAppResumed()
        onPauseOrDispose { }
    }
    // 栞が順に顔を出すのは起動したときだけ。詳細から戻ったときには繰り返さない
    var greeted by rememberSaveable { mutableStateOf(false) }

    SharedTransitionLayout(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        NavHost(
            nav,
            startDestination = "home",
            enterTransition = { fadeIn(tween(220)) },
            exitTransition = { fadeOut(tween(220)) },
            popEnterTransition = { appearBehind },
            popExitTransition = { disappearFirst },
            // 戻るジェスチャーでも同じ動きにする。指定しないと画面全体が縮み、画像の動きと重なって残像に見える
            predictivePopEnterTransition = { appearBehind },
            predictivePopExitTransition = { disappearFirst },
        ) {
            composable("home") {
                HomeScreen(
                    vm, state,
                    greeting = !greeted,
                    onGreeted = { greeted = true },
                    cover = CoverTransition(this@SharedTransitionLayout, this),
                    onOpen = { id -> nav.navigate("bookmark/$id") { launchSingleTop = true } },
                    onSettings = { nav.navigate("settings") { launchSingleTop = true } },
                )
            }
            composable("settings") {
                val sync = container.sync
                val syncState by sync.state.collectAsStateWithLifecycle()
                var signInMessage by remember { mutableStateOf<String?>(null) }
                val signIn = rememberGoogleSignIn(
                    onToken = { token -> signInMessage = null; sync.signIn(token) },
                    onFailure = { message -> signInMessage = message },
                )
                SettingsScreen(
                    state.cardStyle, vm::setCardStyle,
                    state.tapAction, vm::setTapAction,
                    theme, vm::setTheme,
                    sync = if (sync.isAvailable && signIn != null) {
                        { SyncSection(syncState, signInMessage, onSignIn = { signInMessage = null; signIn() }, sync::request, sync::signOut) }
                    } else null,
                    onLicenses = { nav.navigate("licenses") { launchSingleTop = true } },
                    onBack = { nav.popBackStack("home", inclusive = false) },
                )
            }
            composable("licenses") {
                LicensesScreen(container.licenseText, onBack = { nav.popBackStack() })
            }
            composable("bookmark/{id}") { entry ->
                val id = entry.arguments?.read { getStringOrNull("id") }
                val bookmark = state.all.find { it.id == (merged[id] ?: id) }
                if (bookmark != null) {
                    DetailScreen(
                        vm, state, bookmark,
                        cover = CoverTransition(this@SharedTransitionLayout, this),
                        onRead = { nav.navigate("read/${bookmark.id}") { launchSingleTop = true } },
                        onBack = { nav.popBackStack("home", inclusive = false) },
                    )
                }
            }
            composable("read/{id}") { entry ->
                val id = entry.arguments?.read { getStringOrNull("id") }
                val bookmark = state.all.find { it.id == (merged[id] ?: id) }
                if (bookmark != null) {
                    ReaderScreen(vm, state, bookmark, onBack = { nav.popBackStack("read/{id}", inclusive = true) })
                }
            }
        }
    }
}
