package app.shiori

import app.shiori.data.BookmarkRepository
import app.shiori.data.SettingsRepository
import app.shiori.sync.SyncService
import kotlinx.coroutines.CoroutineScope

/** アプリ全体で共有する部品。各プラットフォームの起動処理で作る */
class AppContainer(
    val repository: BookmarkRepository,
    val settings: SettingsRepository,
    val sync: SyncService,
    val appScope: CoroutineScope,
    /** アプリに入れたライセンス文を読む。名前は [app.shiori.ui.LicensesScreen] の一覧にあるもの */
    val licenseText: (String) -> String,
)
