package kr.ac.campusroute.ble

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kr.ac.campusroute.ui.CampusState
import kr.ac.campusroute.ui.CampusViewModel
import kotlinx.coroutines.CancellationException

/** Lives outside the 2D/3D switch so one navigation session owns exactly one scanner. */
@Composable
fun BleRoutePanel(model: CampusViewModel, state: CampusState) {
    val route = state.route ?: return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val feed = remember(context) { BleSignalFeed(context) }
    val loaded = remember(model.campus) { runCatching { loadRoutePatterns(context.assets, model.campus) } }
    val checker = remember(route, loaded) { RoutePatternChecker(route, loaded.getOrDefault(emptyList())) }
    var enabled by rememberSaveable { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var radio by remember { mutableStateOf("수신 꺼짐") }
    var evidence by remember { mutableStateOf(PatternResult(PatternVerdict.UNKNOWN, "BLE 확인 꺼짐")) }
    val latest by rememberUpdatedState(state)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        enabled = feed.permitted()
        radio = if (enabled) "수신 준비" else "근처 기기·정확한 위치 권한 필요"
        revision++
    }
    LaunchedEffect(enabled, lifecycle, checker, revision, state.arrived) {
        checker.reset()
        evidence = PatternResult(PatternVerdict.UNKNOWN, "BLE 확인 대기")
        if (!enabled || state.arrived || loaded.isFailure) {
            radio = if (loaded.isFailure) "비교 자료를 불러오지 못했습니다" else if (state.arrived) "안내 도착 · 수신 종료" else "수신 꺼짐"
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            checker.reset()
            try {
                feed.updates().collect { reading ->
                    radio = reading.message
                    if (reading.reset) {
                        checker.reset()
                        evidence = PatternResult(PatternVerdict.UNKNOWN, reading.message)
                    }
                    val current = latest
                    val fix = current.location.fix
                    val age = fix?.let { SystemClock.elapsedRealtime() - it.elapsedRealtimeMs }
                    val usable = current.location.canFollow && !current.offRoute && fix != null &&
                        !fix.approximate && !fix.isMock && (fix.accuracyMetres ?: Double.MAX_VALUE) <= 30 &&
                        age != null && age in 0..5000
                    if (!usable) {
                        checker.reset()
                        evidence = PatternResult(PatternVerdict.UNKNOWN, "현재 구간 위치 확인 대기")
                    } else reading.window?.let { signals ->
                        evidence = checker.evaluate(signals, current.travelled)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: RuntimeException) {
                evidence = PatternResult(PatternVerdict.UNKNOWN, "BLE 확인 중 오류 · 다시 켜 주세요")
            } finally {
                checker.reset()
                evidence = PatternResult(PatternVerdict.UNKNOWN, "수신 중지 · $radio")
            }
        }
    }
    // GPS reliability changing invalidates a previous match immediately, not on the next window.
    LaunchedEffect(state.location.canFollow, state.offRoute) {
        if (!state.location.canFollow || state.offRoute) {
            checker.reset(); evidence = PatternResult(PatternVerdict.UNKNOWN, "현재 구간 위치 확인 대기")
        }
    }
    Surface(color=MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("BLE 경로 확인 · 시험", style = MaterialTheme.typography.labelMedium)
                Text(if (enabled) evidence.message else radio, style = MaterialTheme.typography.labelSmall,
                    color = if (evidence.verdict == PatternVerdict.DIFFERENT && enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            TextButton(onClick = { details = true }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("상세") }
            FilledTonalButton(shape=RoundedCornerShape(14.dp),enabled = !state.arrived && loaded.isSuccess, onClick = {
                if (enabled) { enabled = false; checker.reset() } else consent = true
            }, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(if (enabled) "끄기" else "켜기") }
        }
    }
    if (consent) AlertDialog(shape=RoundedCornerShape(24.dp),containerColor=MaterialTheme.colorScheme.surface,onDismissRequest = { consent = false }, title = { Text("BLE 경로 확인 켜기") },
        text = { Text("안내 화면이 켜져 있는 동안 주변 센서 ID와 신호 세기를 받아 기존 수집 패턴과 비교합니다. 수신 기록은 메모리에서만 처리하며 화면을 벗어나거나 끄면 삭제합니다. 서버 전송은 없습니다.\n\n기존 데이터의 GPS 출처가 확인되지 않아 시험 기능으로 제공합니다. 패턴 일치가 실제 통과나 올바른 길을 보장하지 않으며, 이동·도착 안내는 GPS를 따릅니다.") },
        confirmButton = { TextButton(onClick = {
            consent = false
            if (feed.permitted()) enabled = true else launcher.launch(BleSignalFeed.permissions())
        }) { Text("동의하고 시작") } }, dismissButton = { TextButton(onClick = { consent = false }) { Text("취소") } })
    if (details) AlertDialog(shape=RoundedCornerShape(24.dp),containerColor=MaterialTheme.colorScheme.surface,onDismissRequest = { details = false }, title = { Text("BLE 경로 패턴") },
        text = { Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            Text(radio)
            Text(evidence.message)
            Text("두 센서 이상의 반복 수신을 10초씩 비교합니다. 세 구간 연속 일치해야 경로 패턴 일치로 표시합니다. 신호가 없거나 비슷한 구간이 여러 곳이면 확인을 보류합니다.\n\n경로 자료가 있는 구간만 비교하며, 다른 패턴이 잡혀도 이탈 확정·자동 재탐색·체크포인트 통과 처리는 하지 않습니다.")
        } }, confirmButton = { TextButton(onClick = { details = false }) { Text("닫기") } },
        dismissButton = { Column {
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text("Bluetooth 설정") }
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", context.packageName, null))) }) { Text("앱 권한 설정") }
        } })
}
