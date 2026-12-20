package app.shiori.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.shiori.model.CardStyle
import app.shiori.model.TapAction
import app.shiori.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath

/** この端末だけの設定。ブックマークと違い、同期の対象にはしない */
class SettingsRepository(private val store: DataStore<Preferences>) {
    private val cardStyleKey = stringPreferencesKey("card_style")

    val cardStyle: Flow<CardStyle> = store.data
        .map { prefs -> CardStyle.entries.find { it.name == prefs[cardStyleKey] } ?: CardStyle.Natural }
        .distinctUntilChanged()

    private val themeKey = stringPreferencesKey("theme")

    val theme: Flow<ThemeMode> = store.data
        .map { prefs -> ThemeMode.entries.find { it.name == prefs[themeKey] } ?: ThemeMode.System }
        .distinctUntilChanged()

    suspend fun setTheme(theme: ThemeMode) {
        store.edit { it[themeKey] = theme.name }
    }

    suspend fun setCardStyle(style: CardStyle) {
        store.edit { it[cardStyleKey] = style.name }
    }

    private val tapActionKey = stringPreferencesKey("tap_action")

    val tapAction: Flow<TapAction> = store.data
        .map { prefs -> TapAction.entries.find { it.name == prefs[tapActionKey] } ?: TapAction.Detail }
        .distinctUntilChanged()

    suspend fun setTapAction(action: TapAction) {
        store.edit { it[tapActionKey] = action.name }
    }

    private val deviceKey = stringPreferencesKey("device_id")
    private val accountKey = stringPreferencesKey("sync_account")
    private val lastSyncKey = longPreferencesKey("last_sync")

    /** 同期に使うGoogleアカウント。ログインしていなければ null */
    val syncAccount: Flow<String?> = store.data.map { it[accountKey] }.distinctUntilChanged()

    /** 最後に同期し終えた時刻 */
    val lastSync: Flow<Long?> = store.data.map { it[lastSyncKey] }.distinctUntilChanged()

    suspend fun setSyncAccount(account: String?) {
        store.edit {
            if (account == null) it.remove(accountKey) else it[accountKey] = account
            it.remove(lastSyncKey)
        }
    }

    suspend fun setLastSync(at: Long) {
        store.edit { it[lastSyncKey] = at }
    }

    /** 同期の置き場所で、この端末のファイルを見分ける名前。初めて使うときに作る */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun deviceId(): String {
        store.data.first()[deviceKey]?.let { return it }
        var id = ""
        store.edit { id = it[deviceKey] ?: Uuid.random().toString().also { new -> it[deviceKey] = new } }
        return id
    }
}

/** @param path 「.preferences_pb」で終わる絶対パス。同じファイルを2つ同時に開かないこと */
fun openSettings(path: String) =
    SettingsRepository(PreferenceDataStoreFactory.createWithPath { path.toPath() })
