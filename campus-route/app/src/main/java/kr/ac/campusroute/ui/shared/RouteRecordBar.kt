package kr.ac.campusroute.ui.shared

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.sharing.RouteRecordingService
import kr.ac.campusroute.ui.*

@Composable
fun RouteRecordBar(model: CampusViewModel,state: CampusState, requestConsent: Boolean = false, releaseVersion: String? = null, onConsentShown: () -> Unit = {}) {
    val context=LocalContext.current
    val active by RouteRecordingService.active.collectAsState()
    val message by RouteRecordingService.message.collectAsState()
    var consent by remember { mutableStateOf(false) }
    LaunchedEffect(requestConsent) { if(requestConsent) { if(active==null) consent=true;onConsentShown() } }
    var failure by remember { mutableStateOf<String?>(null) }
    var includeBle by remember { mutableStateOf(false) }
    fun startRecording() {
        try { context.startForegroundService(Intent(context,RouteRecordingService::class.java).putExtra("destination",state.destination)
            .putExtra("map_release",releaseVersion)
            .putExtra("record_ble",includeBle && kr.ac.campusroute.ble.BleSignalFeed(context).permitted())
            .putExtra("title",model.campus.destinations.firstOrNull { it.id==state.destination }?.name ?: "이동 기록")) }
        catch(e: Exception) { failure="기록 시작 실패 · 위치 권한을 확인하세요" }
    }
    val notifications=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(!granted) failure="알림 권한 없음 · 기록 종료는 앱에서 할 수 있습니다"
        startRecording()
    }
    fun startWithNotification() {
        if(android.os.Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else startRecording()
    }
    val nearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (!kr.ac.campusroute.ble.BleSignalFeed(context).permitted()) failure = "근처 기기 권한 없음 · GPS만 기록"
        startWithNotification()
    }
    LaunchedEffect(consent) { if (consent) includeBle = false }
    Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end=8.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("이동 기록",style=MaterialTheme.typography.labelMedium,fontWeight=FontWeight.Bold)
            Text(failure ?: if(message!="기록 꺼짐") message else "동의한 시점부터 저장",style=MaterialTheme.typography.labelSmall,
                color=if(failure!=null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Button(enabled=active!=null || !state.arrived,shape=RoundedCornerShape(14.dp),contentPadding=PaddingValues(horizontal=12.dp,vertical=8.dp),onClick={
            if(active!=null) context.startService(Intent(context,RouteRecordingService::class.java).setAction(RouteRecordingService.STOP)) else consent=true
        }) { Text(if(active!=null) "기록 종료" else "공유 경로 만들기",style=MaterialTheme.typography.labelMedium) }
    }
    if (consent) AlertDialog(
        onDismissRequest = { consent = false },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("이동 경로를 기록할까요?") },
        text = {
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "지금부터 GPS 위치·시각·정확도와 목적지를 기기에 저장합니다. 화면을 꺼도 알림과 함께 기록하며, GPS가 10초 넘게 끊기면 구간을 나눕니다.\n\n" +
                        "GPS 경로는 직접 삭제할 때까지 기기에 보관합니다. 공유 경로 탭에서 확인하고 직접 제출하면 서버에 전송됩니다. 공개하려면 관리자 승인이 필요합니다.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeBle, onCheckedChange = { includeBle = it })
                    Text("BLE 관측도 수집하고 팀 서버에 전송", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), onClick = {
                consent = false
                failure = null
                if (includeBle && !kr.ac.campusroute.ble.BleSignalFeed(context).permitted()) {
                    nearby.launch(kr.ac.campusroute.ble.BleSignalFeed.permissions())
                } else startWithNotification()
            }) { Text("동의하고 기록 시작") }
        },
        dismissButton = {
            TextButton(modifier = Modifier.fillMaxWidth(), onClick = { consent = false }) { Text("나중에") }
        }
    )
}
