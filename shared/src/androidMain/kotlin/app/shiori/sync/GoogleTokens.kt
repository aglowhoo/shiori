package app.shiori.sync

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** Googleドライブの、Shioriだけが使う場所を読み書きする許可。ほかのファイルは見えない */
private const val DRIVE_APP_DATA = "https://www.googleapis.com/auth/drive.appdata"

/** @param account null なら、どのアカウントを使うかを選んでもらう */
internal fun driveAuthorization(account: String?): AuthorizationRequest =
    AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_APP_DATA)))
        .apply { if (account != null) setAccount(Account(account, "com.google")) }
        .build()

/** 端末のGoogleアカウントから、ドライブを使う鍵をもらう。一度許可していれば画面は出ない */
class GoogleTokens(context: Context) : AccessTokens {
    private val client = Identity.getAuthorizationClient(context.applicationContext)

    override suspend fun token(account: String): String {
        val result = try {
            client.authorize(driveAuthorization(account)).await()
        } catch (e: ApiException) {
            throw SyncException(if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) SyncProblem.Offline else SyncProblem.SignInExpired, cause = e)
        }
        // 許可を取り消された、アカウントが端末から消えたなど。画面で選び直してもらう
        if (result.hasResolution()) throw SyncException(SyncProblem.SignInExpired)
        return result.accessToken ?: throw SyncException(SyncProblem.SignInExpired)
    }

    override suspend fun forget(token: String) {
        runCatching { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
    }
}

internal suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
