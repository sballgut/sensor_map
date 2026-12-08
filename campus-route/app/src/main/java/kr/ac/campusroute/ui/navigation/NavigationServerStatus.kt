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
import kr.ac.campusroute.sharing.RecordingStore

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
                    val status=when { base.isBlank()->"서버 미설정";reachable->"서버 연결됨";!online->"인터넷 없음";else->"서버 연결 불가" }
                    val pending=runCatching {
                        ObservationStore(context).use { it.countPending()+it.countFailed() } + RecordingStore(context).all().count { it["state"]?.asString in setOf("queued","unknown") && it.has("server") }
                    }.getOrNull()
                    status+" · 전송 대기 "+(pending?.let { "${it}건" } ?: "확인 불가")
                }
                delay(30000)
            }
        }
    }
    Text(text,style=MaterialTheme.typography.labelSmall)
}
