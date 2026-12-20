package app.shiori.sync

/** 同期の置き場所にあるファイル。[version] は中身が変わるたびに変わる */
data class RemoteFile(val id: String, val name: String, val version: String, val properties: Map<String, String> = emptyMap())

/** 同期の置き場所。今はGoogleドライブの、Shioriだけが使う場所 */
interface RemoteFiles {
    suspend fun list(): List<RemoteFile>
    suspend fun read(id: String): ByteArray
    suspend fun create(name: String, data: ByteArray, properties: Map<String, String> = emptyMap()): RemoteFile
    suspend fun update(id: String, data: ByteArray, properties: Map<String, String> = emptyMap()): RemoteFile
    suspend fun delete(id: String)
}

/** ログインしたアカウントで置き場所を開く */
interface SyncBackend {
    fun files(account: String): RemoteFiles

    /** ログインの画面で受け取った鍵から、アカウントのメールアドレスを調べる */
    suspend fun accountOf(token: String): String
}

/** 置き場所を使うための鍵。端末ごとのログインの仕組みからもらう */
interface AccessTokens {
    /** @throws SyncException ログインし直しが必要なとき */
    suspend fun token(account: String): String

    /** 期限切れなどで使えなかった鍵を捨て、次は新しい鍵をもらう */
    suspend fun forget(token: String)
}

enum class SyncProblem {
    /** つながっていない。つながれば直る */
    Offline,
    /** ログインし直してもらう必要がある */
    SignInExpired,
    /** 新しい版のShioriで保存されたデータがある */
    NewerApp,
    Other,
}

class SyncException(val problem: SyncProblem, message: String? = null, cause: Throwable? = null) : Exception(message, cause)
