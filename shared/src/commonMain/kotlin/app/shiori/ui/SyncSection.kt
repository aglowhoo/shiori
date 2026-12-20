package app.shiori.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.shiori.sync.SyncProblem
import app.shiori.sync.SyncState
import app.shiori.sync.SyncStatus
import kotlin.time.Clock
import kotlinx.coroutines.delay

/**
 * 設定画面の「同期」。ログインしていなければログインを勧め、していれば同期の様子を見せる。
 * @param signInMessage ログインの画面でうまくいかなかったときの説明
 * @param onSignIn ログインの画面を出す
 */
@Composable
fun SyncSection(
    state: SyncState,
    signInMessage: String?,
    onSignIn: () -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val running = state.status == SyncStatus.Running
    var confirming by remember { mutableStateOf(false) }

    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val account = state.account
        if (account == null) {
            Text(
                "Googleアカウントでログインすると、ほかの端末とブックマークをそろえられます。" +
                    "保存先は、あなたのGoogleドライブの中にある、Shioriだけが使う見えない場所です。",
                style = type.bodyMedium,
                color = colors.onSurface,
            )
            val failure = signInMessage ?: (state.status as? SyncStatus.Failed)?.let { "ログインできませんでした。もう一度お試しください。" }
            failure?.let { Text(it, style = type.bodyMedium, color = colors.onSurfaceVariant) }
            SyncButton(if (running) "ログインしています" else "Googleでログイン", isBusy = running, onClick = onSignIn)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(account, style = type.titleSmall, color = colors.onSurface)
                Text(statusText(state), style = type.bodyMedium, color = colors.onSurfaceVariant)
            }
            val expired = (state.status as? SyncStatus.Failed)?.problem == SyncProblem.SignInExpired
            if (expired) SyncButton("もう一度ログイン", isBusy = false, onClick = onSignIn)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onSyncNow, enabled = !running && !expired) { Text("今すぐ同期") }
                TextButton({ confirming = true }) { Text("ログアウト") }
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("ログアウトしますか？") },
            text = { Text("この端末のブックマークは残ります。ほかの端末とはそろわなくなります。") },
            confirmButton = { TextButton({ confirming = false; onSignOut() }) { Text("ログアウト") } },
            dismissButton = { TextButton({ confirming = false }) { Text("キャンセル") } },
        )
    }
}

@Composable
private fun SyncButton(text: String, isBusy: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = { if (!isBusy) onClick() },
        modifier = Modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
    ) {
        if (isBusy) CircularProgressIndicator(Modifier.padding(end = 10.dp).size(18.dp), color = colors.onPrimary, strokeWidth = 2.dp)
        Text(text)
    }
}

/** 「3分前」などが古くならないよう、ときどき書き直す */
@Composable
private fun statusText(state: SyncState): String {
    val minute by produceState(0L) {
        while (true) {
            value = Clock.System.now().toEpochMilliseconds() / 60_000
            delay(30_000)
        }
    }
    // 時刻が進むたびに書き直す
    return remember(state, minute) { describe(state) }
}

private fun describe(state: SyncState): String {
    return when (val status = state.status) {
        SyncStatus.Running -> "同期しています…"
        is SyncStatus.Failed -> when (status.problem) {
            SyncProblem.Offline -> "インターネットにつながっていないため、同期できませんでした。つながったら同期します。"
            SyncProblem.SignInExpired -> "ログインの期限が切れました。もう一度ログインしてください。"
            SyncProblem.NewerApp -> "新しい版のShioriで保存されたデータがあります。アプリを更新してください。"
            SyncProblem.Other -> "同期できませんでした。しばらくしてから「今すぐ同期」を押してください。"
        }
        SyncStatus.Idle -> state.lastSync?.let { "最後の同期：${timeAgo(it)}" } ?: "まだ同期していません"
    }
}
