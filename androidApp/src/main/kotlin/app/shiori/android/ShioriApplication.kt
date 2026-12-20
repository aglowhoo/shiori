package app.shiori.android

import android.app.Application
import android.app.UiModeManager
import android.os.Build
import androidx.room3.Room
import app.shiori.AppContainer
import app.shiori.data.ArticleStore
import app.shiori.data.BookmarkRepository
import app.shiori.data.HtmlMetaFetcher
import app.shiori.data.ShioriDatabase
import app.shiori.data.TweetReader
import app.shiori.data.buildShiori
import app.shiori.data.nameImageRequests
import app.shiori.data.openSettings
import app.shiori.model.ThemeMode
import app.shiori.sync.DriveBackend
import app.shiori.sync.GoogleTokens
import app.shiori.sync.SyncEngine
import app.shiori.sync.SyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ShioriApplication : Application() {
    val container: AppContainer by lazy {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val database = Room.databaseBuilder<ShioriDatabase>(this, getDatabasePath("shiori.db").absolutePath)
            .buildShiori(Dispatchers.IO)
        // 画像は容量が大きく、バックアップの上限を超えてしまうので対象外の場所に置く
        val articles = ArticleStore(noBackupFilesDir.resolve("articles"), renderer = WebViewRenderer(this))
        val repository = BookmarkRepository(database.dao(), HtmlMetaFetcher(), scope, TweetReader(), articles)
        val settings = openSettings(filesDir.resolve("settings.preferences_pb").absolutePath)
        val engine = SyncEngine(database.dao(), repository, settings::deviceId)
        AppContainer(
            repository = repository,
            settings = settings,
            sync = SyncService(engine, DriveBackend(GoogleTokens(this)), settings, repository.changes, scope),
            appScope = scope,
            licenseText = { name -> assets.open("licenses/$name").bufferedReader().use { it.readText() } },
        )
    }

    override fun onCreate() {
        super.onCreate()
        nameImageRequests()
        container.repository.resumePendingWork()
        container.sync.start()
        // 起動画面も選んだ配色で出るよう、端末にも伝えておく（Android 12以降）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val system = getSystemService(UiModeManager::class.java)
            container.appScope.launch {
                container.settings.theme.collect { theme ->
                    system.setApplicationNightMode(
                        when (theme) {
                            ThemeMode.System -> UiModeManager.MODE_NIGHT_AUTO
                            ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                            ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
                        },
                    )
                }
            }
        }
    }
}
