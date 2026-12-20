package app.shiori.sync

import app.shiori.data.SettingsRepository
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Running : SyncStatus
    data class Failed(val problem: SyncProblem) : SyncStatus
}

/**
 * @property account ログインしているGoogleアカウント
 * @property lastSync 最後に同期し終えた時刻
 */
data class SyncState(
    val account: String? = null,
    val lastSync: Long? = null,
    val status: SyncStatus = SyncStatus.Idle,
)

/**
 * いつ同期するかを決める。アプリを開いたとき、手元で何か変えて少したったとき、「今すぐ同期」を押したとき。
 * @param backend この端末で同期を使えなければ null
 * @param changes 手元の内容が変わるたびに流れる
 */
class SyncService(
    private val engine: SyncEngine,
    private val backend: SyncBackend?,
    private val settings: SettingsRepository,
    private val changes: Flow<Unit>,
    private val scope: CoroutineScope,
) {
    val isAvailable: Boolean get() = backend != null

    private val status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    val state: StateFlow<SyncState> field = MutableStateFlow(SyncState())

    private val requests = Channel<Unit>(Channel.CONFLATED)

    @OptIn(FlowPreview::class)
    fun start() {
        if (backend == null) return
        scope.launch {
            combine(settings.syncAccount, settings.lastSync, status, ::SyncState).collect { state.value = it }
        }
        scope.launch { for (request in requests) runOnce() }
        // 同期で届いた変更でも流れるが、そのあとの同期では送るものがないので、それ以上は続かない
        scope.launch { changes.drop(1).debounce(4.seconds).collect { request() } }
        request()
    }

    fun request() {
        requests.trySend(Unit)
    }

    /** アプリが前に出たとき。少し前に同期したばかりなら何もしない */
    fun onAppResumed() {
        val last = state.value.lastSync ?: 0
        if (now() - last > 1.minutes.inWholeMilliseconds) request()
    }

    /** ログインの画面で受け取った鍵で、アカウントを覚えて同期を始める */
    fun signIn(token: String) {
        val backend = backend ?: return
        scope.launch {
            status.value = SyncStatus.Running
            try {
                val account = backend.accountOf(token)
                engine.reset()
                settings.setSyncAccount(account)
                status.value = SyncStatus.Idle
                request()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.value = SyncStatus.Failed((e as? SyncException)?.problem ?: SyncProblem.Other)
            }
        }
    }

    /** ログインの画面でうまくいかなかったとき */
    fun signInFailed() {
        status.update { SyncStatus.Failed(SyncProblem.Other) }
    }

    /** この端末のブックマークはそのまま残す */
    fun signOut() {
        scope.launch {
            settings.setSyncAccount(null)
            engine.reset()
            status.value = SyncStatus.Idle
        }
    }

    private suspend fun runOnce() {
        val backend = backend ?: return
        val account = settings.syncAccount.first() ?: return
        status.value = SyncStatus.Running
        try {
            engine.sync(backend.files(account))
            // 同期している間にログアウトしていたら、時刻は残さない
            if (settings.syncAccount.first() == account) settings.setLastSync(now())
            status.value = SyncStatus.Idle
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status.value = SyncStatus.Failed((e as? SyncException)?.problem ?: SyncProblem.Other)
        }
    }

    private fun now() = Clock.System.now().toEpochMilliseconds()
}
