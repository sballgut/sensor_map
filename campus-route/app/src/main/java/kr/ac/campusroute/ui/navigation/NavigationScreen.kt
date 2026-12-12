package kr.ac.campusroute.ui.navigation

import android.opengl.GLSurfaceView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import kr.ac.campusroute.ui.map.CampusMapPanel
import kr.ac.campusroute.ui.map.DeviceLocationBinding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import kr.ac.campusroute.rendering.CampusRenderer
import kr.ac.campusroute.domain.model.RouteOrigin
import androidx.compose.ui.graphics.Color
import kr.ac.campusroute.routing.routePose
import kr.ac.campusroute.location.projectWgs84
import kr.ac.campusroute.ui.map.locationMessage
import kr.ac.campusroute.ui.*
import kr.ac.campusroute.ui.map.MapAttribution
import kotlin.math.ceil

@Composable
fun NavigationScreen(model: CampusViewModel, state: CampusState, location: DeviceLocationBinding, footer: @Composable () -> Unit) {
    val headingDegrees=location.headingDegrees
    val route = state.route ?: return
    val routePose = routePose(route, state.travelled)
    val fix=location.state.fix
    val usable=location.state.canFollow && (fix?.accuracyMetres ?: Double.MAX_VALUE)<=kr.ac.campusroute.routing.GuidanceCriteria.VALID_FIX_MAX_ACCURACY_METRES
    // RF-11: without a current position the last known one is only drawn, hollow, where it was measured. Progress,
    // remaining distance and the instruction above still come from the guidance state alone.
    val lastOnly=fix==null && location.state.lastKnown!=null
    val point=(fix ?: location.state.lastKnown)?.let { projectWgs84(it.latitude,it.longitude,model.campus.originLatitude,model.campus.originLongitude) }
    val pose=routePose.copy(position=point ?: routePose.position,arrived=state.arrived,
        heading=(headingDegrees ?: fix?.bearingDegrees)?.let { Math.toRadians(it) } ?: routePose.heading)
    val context = LocalContext.current
    val renderer = remember(route) { CampusRenderer(model.campus, route).apply { target=pose; showUserMarker=point!=null; userMarkerReliable=usable; userMarkerLastKnown=lastOnly } }
    val surface = remember(route, context) { GLSurfaceView(context).apply { setEGLContextClientVersion(2); setEGLConfigChooser(8, 8, 8, 8, 24, 0); preserveEGLContextOnPause = true; setRenderer(renderer) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(surface, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> surface.onResume()
                Lifecycle.Event.ON_PAUSE -> surface.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) surface.onResume()
        onDispose { lifecycle.removeObserver(observer); surface.onPause() }
    }
    SideEffect {
        renderer.target = pose
        renderer.showUserMarker = point != null
        renderer.userMarkerReliable = usable
        renderer.userMarkerLastKnown = lastOnly
        renderer.userAccuracyMetres = fix?.accuracyMetres
        renderer.userHeadingKnown = location.state.canFollow && (headingDegrees != null || fix?.bearingDegrees != null)
    }
    val accent=if(route.origin==RouteOrigin.SHARED) Color(0xFF16834A) else MaterialTheme.colorScheme.primary
    var recenterKey by remember { mutableIntStateOf(0) }
    var footerHeight by remember { mutableIntStateOf(0) }
    val footerInset=with(LocalDensity.current) { footerHeight.toDp() }
    val destination=model.campus.destinations.firstOrNull { it.id==state.destination }?.name ?: "목적지"
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val headerLimit=maxHeight*.30f
        val footerLimit=maxHeight*.48f
        if(state.mapPreview) {
            key(recenterKey) { CampusMapPanel(model.campus,route,state.destination,location.state,Modifier.fillMaxSize(),
                onDestinationSelected={},onRequestLocation=location.requestPermission,onOpenLocationSettings=location.openSettings,
                permissionDenied=location.denied,headingDegrees=headingDegrees,bottomOverlayInset=footerInset,
                showControls=false) }
        } else {
            AndroidView(factory={surface},modifier=Modifier.fillMaxSize().clipToBounds())
            Box(Modifier.align(Alignment.BottomStart).padding(bottom=footerInset).padding(8.dp)) { MapAttribution() }
        }
        Surface(Modifier.align(Alignment.TopCenter).padding(12.dp).fillMaxWidth(),
            shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface,shadowElevation=6.dp) {
            Column(Modifier.heightIn(max=headerLimit).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Text(if(state.sharedApproach) "공유 시작점까지 안내" else if(route.origin==RouteOrigin.SHARED)
                        (if(state.sharedMidEntry) "공유 경로 안내 · 중간 진입" else "공유받은 경로 안내") else "현재 위치로 안내 중",
                        modifier=Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=accent)
                    TextButton(onClick={
                        if(usable && point!=null) {
                            recenterKey++
                            android.widget.Toast.makeText(context,"현재 위치를 기준으로 표시 중이에요.",android.widget.Toast.LENGTH_SHORT).show()
                        } else when(location.state.condition) {
                            kr.ac.campusroute.location.LocationCondition.PERMISSION_REQUIRED -> if(location.denied) location.openSettings() else location.requestPermission()
                            kr.ac.campusroute.location.LocationCondition.DISABLED -> location.openSettings()
                            else -> android.widget.Toast.makeText(context,"정확한 위치 수신을 기다리고 있어요.",android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },contentPadding=PaddingValues(horizontal=8.dp)) { Text("내 위치",style=MaterialTheme.typography.labelSmall) }
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    Surface(shape=RoundedCornerShape(12.dp),color=accent) {
                        Text(when { pose.arrived -> "✓"; !usable || state.offRoute -> "!"; pose.instruction.contains("오른") -> "↱"; pose.instruction.contains("왼") -> "↰"; else -> "↑" },
                            Modifier.padding(horizontal=12.dp,vertical=6.dp),color=Color.White,style=MaterialTheme.typography.titleLarge)
                    }
                    Text(if(pose.arrived) "목적지 인근 도착" else if(!usable) "정확한 위치 수신 대기" else if(state.offRoute) "경로 이탈"
                        else "${ceil(pose.nextDistance).toInt()}m · ${pose.instruction}",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
                }
                Text("$destination · 남은 거리 ${ceil(pose.remaining).toInt()}m",style=MaterialTheme.typography.bodySmall)
                locationMessage(location.state).takeIf { it.isNotBlank() }?.let {
                    Text(it,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { footerHeight=it.height }
            .padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Surface(shape=RoundedCornerShape(12.dp),color=MaterialTheme.colorScheme.surface) {
                Text(state.message ?: if(!usable) "위치 갱신을 기다리는 동안 이동 표시를 멈춥니다." else "수신한 위치와 이동 표시를 함께 갱신합니다.",
                    Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=8.dp),style=MaterialTheme.typography.labelSmall,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Surface(shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface,shadowElevation=8.dp) {
                Column(Modifier.fillMaxWidth().heightIn(max=footerLimit).verticalScroll(rememberScrollState()).padding(8.dp),
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        FilledTonalButton(onClick=model::start,enabled=!state.planning && !state.arrived,
                            modifier=Modifier.weight(1f).heightIn(min=48.dp),shape=RoundedCornerShape(14.dp),contentPadding=PaddingValues(4.dp)) { Text("다시 찾기",style=MaterialTheme.typography.labelMedium) }
                        FilledTonalButton(onClick=model::toggleMap,modifier=Modifier.weight(1f).heightIn(min=48.dp),
                            shape=RoundedCornerShape(14.dp),contentPadding=PaddingValues(4.dp)) { Text(if(state.mapPreview) "3D 지도" else "2D 지도",style=MaterialTheme.typography.labelMedium) }
                        TextButton(onClick=model::end,modifier=Modifier.weight(1f).heightIn(min=48.dp),shape=RoundedCornerShape(14.dp),
                            contentPadding=PaddingValues(4.dp)) { Text("안내 종료",color=MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.labelMedium) }
                    }
                    HorizontalDivider(Modifier.padding(horizontal=12.dp))
                    NavigationServerStatus()
                    footer()
                }
            }
        }
    }
}
