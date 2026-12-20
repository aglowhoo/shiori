package app.shiori

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.shiori.data.SettingsRepository
import app.shiori.model.CardStyle
import app.shiori.model.TapAction
import app.shiori.model.ThemeMode
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class SettingsTest {
    @Test fun settingsSurviveRestart() = runBlocking {
        val file = Files.createTempDirectory("shiori").resolve("settings.preferences_pb").toFile()
        suspend fun <T> opened(block: suspend (SettingsRepository) -> T): T {
            val job = Job()
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
            return block(SettingsRepository(store)).also { job.cancelAndJoin() }
        }
        opened {
            assertEquals(CardStyle.Natural, it.cardStyle.first())
            it.setCardStyle(CardStyle.Uniform)
            assertEquals(ThemeMode.System, it.theme.first())
            it.setTheme(ThemeMode.Light)
        }
        assertEquals(CardStyle.Uniform to ThemeMode.Light, opened { it.cardStyle.first() to it.theme.first() })
        // 押したときの動きは、はじめは詳細。ヘッドラインも選べる
        assertEquals(TapAction.Detail, opened { it.tapAction.first() })
        opened { it.setTapAction(TapAction.OpenPage); it.setCardStyle(CardStyle.Headline) }
        assertEquals(TapAction.OpenPage to CardStyle.Headline, opened { it.tapAction.first() to it.cardStyle.first() })
        // 同期でこの端末を見分ける名前は、作り直さない
        val device = opened { it.deviceId() }
        assertEquals(device, opened { it.deviceId() })
        opened { it.setSyncAccount("someone@example.com"); it.setLastSync(1) }
        assertEquals("someone@example.com" to 1L, opened { it.syncAccount.first() to it.lastSync.first() })
        // ログアウトしたら、最後に同期した時刻も忘れる
        opened { it.setSyncAccount(null) }
        assertEquals(null to null, opened { it.syncAccount.first() to it.lastSync.first() })
    }
}
