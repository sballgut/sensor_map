package kr.ac.campusroute.sharing

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import androidx.core.app.ServiceCompat
import kr.ac.campusroute.MainActivity
import kr.ac.campusroute.location.MapFix
import kotlinx.coroutines.flow.MutableStateFlow

class RouteRecordingService: Service() {
    companion object {
        val active=MutableStateFlow<String?>(null)
        val message=MutableStateFlow("기록 꺼짐")
        const val STOP="stop"
    }
    private var bleStarted = false
    private var recorder: RouteRecording?=null
    private lateinit var store: RecordingStore
    private lateinit var manager: LocationManager
    private val listener=object: LocationListener {
        override fun onLocationChanged(location: Location) {
            val recording=recorder ?: return
            val fix=runCatching { MapFix(location.latitude,location.longitude,if(location.hasAccuracy()) location.accuracy.toDouble() else null,
                location.time,location.elapsedRealtimeNanos/1_000_000,source=location.provider ?: "",isMock=if(Build.VERSION.SDK_INT>=31) location.isMock else location.isFromMockProvider) }.getOrNull() ?: return
            if(recording.append(fix,SystemClock.elapsedRealtime())) {
                try {
                    val row=store.read(recording.id);row.add("body",recording.payload(row["body"].asJsonObject["title"].asString));store.write(row)
                    message.value="GPS ${recording.points.size()}점 기록 중" + if (bleStarted) " · BLE 수집 요청됨" else ""
                    if(recording.points.size()>=5000) finish("기록 한도 도달 · 기기에 저장됨")
                } catch (_: Exception) { finish("저장 오류 · 기록 중지") }
            }
        }
        override fun onProviderDisabled(provider: String) { message.value="GPS 꺼짐 · 기록점 수신 대기" }
        override fun onProviderEnabled(provider: String) { message.value="GPS 기록 재개 대기" }
        @Deprecated("Legacy callback") override fun onStatusChanged(provider: String?,status: Int,extras: Bundle?) { }
    }
    override fun onCreate() { super.onCreate();store=RecordingStore(this);manager=getSystemService(LocationManager::class.java) }
    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?,flags: Int,startId: Int): Int {
        if(intent?.action==STOP) { finish("기록 종료 · 기기에 저장됨");return START_NOT_STICKY }
        if(recorder!=null) return START_NOT_STICKY
        try {
            check(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) { "정확한 위치 권한 필요" }
            val destination=intent?.getStringExtra("destination") ?: error("목적지 없음")
            val app = application as kr.ac.campusroute.CampusApplication
            val release = intent.getStringExtra("map_release")?.let { version ->
                require(com.example.sensorae.ReleaseInstaller.safeVersion(version))
                java.io.File(java.io.File(filesDir, "releases"), version)
            }
            val campus = app.campus(release)
            check(campus.destinations.any { it.id==destination })
            check(store.all().size<20) { "기록 20개 한도 · 이전 기록을 삭제하세요" }
            val channel=NotificationChannel("route_recording","경로 기록",NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
            val stop=PendingIntent.getService(this,1,Intent(this,RouteRecordingService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE)
            val notification=Notification.Builder(this,"route_recording").setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("Campus Route 경로 기록 중").setContentText("화면을 꺼도 GPS 기록 · 종료 시 기기에 보관")
                .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null,"기록 종료",stop).build()).build()
            ServiceCompat.startForeground(this,41,notification,if(Build.VERSION.SDK_INT>=29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            val recording=RouteRecording(campus,destination,System.currentTimeMillis())
            store.create(recording.payload(intent?.getStringExtra("title")?.take(100)?.ifBlank { "이동 기록" } ?: "이동 기록"))
            recorder=recording;active.value=recording.id;message.value="GPS 기록 시작 · 수신 대기"
            if (intent?.getBooleanExtra("record_ble", false) == true) {
                bleStarted = com.example.sensorae.CollectionEngine.get(this).startRouteBle(recording.id, recording.consentAt)
                if (!bleStarted) message.value = "GPS 기록 중 · BLE 사용 불가"
            }
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000,0f,listener,Looper.getMainLooper())
        } catch(e: Exception) { finish(e.message ?: "기록을 시작하지 못했습니다") }
        return START_NOT_STICKY
    }
    private fun stopBle() {
        if (bleStarted) recorder?.let { com.example.sensorae.CollectionEngine.get(this).stopRouteBle(it.id) }
        bleStarted = false
    }
    private fun finish(text: String) {
        stopBle()
        runCatching { manager.removeUpdates(listener) }
        recorder?.let { runCatching { store.mark(it.id,"ready") } }
        recorder=null;active.value=null;message.value=text
        stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()
    }
    override fun onDestroy() { stopBle();runCatching { manager.removeUpdates(listener) };recorder?.let { runCatching { store.mark(it.id,"ready") } };recorder=null;active.value=null;super.onDestroy() }
    override fun onBind(intent: Intent?) = null
}
