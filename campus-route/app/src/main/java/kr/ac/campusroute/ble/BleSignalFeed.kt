package kr.ac.campusroute.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import com.example.sensorae.SensorIdentity
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

/** Foreground-only adapter of ae-base CollectionEngine's 0x181a scanner.
 * No DB, MAC capture, GPS listener, upload worker or TeamBridge replacement.
 */
data class BleReading(val message: String, val sensorCount: Int = 0,
                      val window: Map<String, Double>? = null, val reset: Boolean = false)
class BleSignalFeed(context: Context) {
    private val context = context.applicationContext
    companion object {
        val ENV_UUID: ParcelUuid = ParcelUuid.fromString("0000181a-0000-1000-8000-00805f9b34fb")
        fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 31)
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    private fun locationEnabled(): Boolean {
        val manager = context.getSystemService(LocationManager::class.java)
        return if (Build.VERSION.SDK_INT >= 28) manager.isLocationEnabled else
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }
    fun permitted() = permissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    @SuppressLint("MissingPermission") // Explicit permission checks at start and each tick; revocation is caught.
    fun updates() = callbackFlow {
        if (!permitted()) { trySend(BleReading("근처 기기·정확한 위치 권한 필요", reset = true)); close(); return@callbackFlow }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        val window = SignalWindow()
        val recent = mutableMapOf<String, Long>()
        var running = true
        var scanner: BluetoothLeScanner? = null
        var failure: String? = null
        var callback: ScanCallback? = null
        var started = SystemClock.elapsedRealtime()
        var lastWindow = started
        fun halt() {
            val old = callback
            callback = null
            if (old != null) try { scanner?.stopScan(old) } catch (_: RuntimeException) { }
            window.clear(); recent.clear()
        }
        fun begin() {
            scanner = adapter?.bluetoothLeScanner ?: error("Bluetooth를 켜 주세요")
            val current = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) { receive(result) }
                override fun onBatchScanResults(results: MutableList<ScanResult>) { results.forEach(::receive) }
                private fun receive(result: ScanResult) {
                    if (!running || callback !== this) return
                    val record = result.scanRecord ?: return
                    if (record.getServiceData(ENV_UUID) == null) return
                    val id = SensorIdentity.normalize(record.deviceName) ?: return
                    val now = SystemClock.elapsedRealtime()
                    val measured = result.timestampNanos / 1_000_000
                    if (measured < started || measured > now || now - measured > 3000 || result.rssi !in -104..0) return
                    recent[id] = maxOf(recent[id] ?: 0, measured)
                    window.add(id, result.rssi, measured, now)
                }
                override fun onScanFailed(errorCode: Int) {
                    if (callback === this) failure = "BLE 수신 실패($errorCode) · 껐다 다시 켜 주세요"
                }
            }
            callback = current
            scanner!!.startScan(listOf(ScanFilter.Builder().setServiceData(ENV_UUID, byteArrayOf()).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(), current)
        }
        try {
            if (adapter == null) error("BLE를 지원하지 않는 기기입니다")
            if (!adapter.isEnabled) error("Bluetooth를 켜 주세요")
            begin()
            trySend(BleReading("센서 수신 대기", reset = true))
        } catch (e: RuntimeException) {
            halt(); trySend(BleReading(if (e is SecurityException) "BLE 권한 필요" else e.message ?: "BLE 시작 실패", reset = true))
            close(); return@callbackFlow
        }
        val ticker = launch {
            while (isActive) {
                delay(1000)
                val now = SystemClock.elapsedRealtime()
                val problem = try {
                    when {
                        !permitted() -> "BLE 권한이 해제됐습니다"
                        !adapter!!.isEnabled -> "Bluetooth가 꺼졌습니다"
                        !locationEnabled() -> "위치 서비스를 켜 주세요"
                        else -> failure
                    }
                } catch (_: SecurityException) { "BLE 권한 필요" }
                if (problem != null) {
                    halt(); trySend(BleReading(problem, reset = true)); close(); break
                }
                recent.entries.removeAll { now - it.value > 5000 }
                if (now - started >= 240000) {
                    halt(); trySend(BleReading("수신 갱신 중", reset = true)); delay(1000)
                    started = SystemClock.elapsedRealtime(); lastWindow = started
                    try { begin() } catch (_: RuntimeException) { trySend(BleReading("BLE 재시작 실패", reset = true)); close(); break }
                } else if (now - lastWindow >= 10000) {
                    val signals = window.finish(now); lastWindow = now
                    trySend(BleReading("센서 ${recent.size}개 수신", recent.size, signals, recent.isEmpty()))
                } else trySend(BleReading(if (recent.isEmpty()) "BLE 신호 없음 · 확인 불가" else "센서 ${recent.size}개 수신", recent.size, reset = recent.isEmpty()))
            }
        }
        awaitClose { running = false; ticker.cancel(); halt() }
    }
}
