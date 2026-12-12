package kr.ac.campusroute.ui.navigation

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import java.net.HttpURLConnection
import java.net.URI
import com.example.sensorae.ObservationStore
import com.example.sensorae.ScanWindowStore
import com.google.gson.JsonObject
import kr.ac.campusroute.sharing.RecordingStore

/** What the 30-second check found about the team server. The four wordings are fixed. */
enum class ServerReach(val label: String) { NOT_SET("서버 미설정"), CONNECTED("서버 연결됨"), OFFLINE("인터넷 없음"), UNREACHABLE("서버 연결 불가") }

fun serverReach(configured: Boolean, reachable: Boolean, online: Boolean): ServerReach = when {
    !configured -> ServerReach.NOT_SET
    reachable -> ServerReach.CONNECTED
    !online -> ServerReach.OFFLINE
    else -> ServerReach.UNREACHABLE
}

/** One local queue: [pending] has no server answer yet, [failed] was refused by the server and is not sent again. */
data class QueueCounts(val pending: Int, val failed: Int)

/**
 * RF-20, RF-24. Waiting: observations and scan-window samples without a server answer, plus route recordings whose
 * submission is queued or unanswered. Failed: observations and scan-window samples the server refused. A recording
 * the server refused for its format is shown on the records screen and is not counted here.
 */
fun transferCounts(observations: QueueCounts, windows: QueueCounts, recordings: List<JsonObject>): QueueCounts =
    QueueCounts(observations.pending+windows.pending+recordings.count(::awaitsServer),observations.failed+windows.failed)

private fun awaitsServer(row: JsonObject): Boolean = row.has("server") && row["state"]?.takeIf { it.isJsonPrimitive }?.asString in setOf("queued","unknown")

/** The one small line under the guidance screen. Failed is shown apart from waiting, and only when there is any. */
fun navigationStatusText(reach: ServerReach, counts: QueueCounts?): String =
    reach.label+" · 전송 대기 "+(counts?.let { "${it.pending}건" } ?: "확인 불가")+
        (counts?.takeIf { it.failed>0 }?.let { " · 전송 실패 ${it.failed}건" } ?: "")

@Composable
fun NavigationServerStatus() {
    val context=LocalContext.current
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    var text by remember { mutableStateOf("서버 확인 중 · 전송 대기 확인 중") }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while(isActive) {
                text=withContext(Dispatchers.IO) {
                    val base=context.getSharedPreferences("route_server",0).getString("url","").orEmpty().trim().trimEnd('/')
                    val cm=context.getSystemService(ConnectivityManager::class.java)
                    val online=cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)==true
                    val reachable=if(base.isBlank()) false else runCatching {
                        val uri=URI(base)
                        require(uri.scheme in listOf("http","https") && uri.host!=null && uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null && uri.path.isNullOrEmpty())
                        val c=URI(base+"/health").toURL().openConnection() as HttpURLConnection
                        try { c.connectTimeout=2000;c.readTimeout=2000;c.instanceFollowRedirects=false;c.responseCode==200 } finally { c.disconnect() }
                    }.getOrDefault(false)
                    val counts=runCatching {
                        val observations=ObservationStore(context).let { store -> try { QueueCounts(store.countPending(),store.countFailed()) } finally { store.close() } }
                        val windows=ScanWindowStore(context).let { store -> try { QueueCounts(store.countPending(),store.countFailed()) } finally { store.close() } }
                        transferCounts(observations,windows,RecordingStore(context).all())
                    }.getOrNull()
                    navigationStatusText(serverReach(base.isNotBlank(),reachable,online),counts)
                }
                delay(30000)
            }
        }
    }
    Text(text,style=MaterialTheme.typography.labelSmall)
}
