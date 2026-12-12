package kr.ac.campusroute.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.shadow
import kr.ac.campusroute.sharing.SharedRouteStore
import kr.ac.campusroute.sharing.StoredRouteStatus
import kr.ac.campusroute.ui.shared.RouteExchangeScreen
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.ui.*
import kr.ac.campusroute.ui.shared.SharedStartDirection
import kotlin.math.ceil

/** Route geometry is calculated before guidance; preview never advances the user. */
@Composable
fun RoutePreviewScreen(model: CampusViewModel, state: CampusState, location: DeviceLocationBinding, showSensors: Boolean = false, bleLayers: BleMapLayers = BleMapLayers.Off) {
    val context=LocalContext.current
    val store=remember(context,model.campus) { SharedRouteStore(context,model.campus) }
    var routes by remember { mutableStateOf(store.entries()) }
    var selectedId by remember(state.destination) { mutableStateOf<String?>(null) }
    var selectingDeparture by remember { mutableStateOf(false) }
    if(selectingDeparture) {
        DestinationSearchScreen(model,onBack={selectingDeparture=false},onSelected={model.previewFromDeparture(it);selectedId=null;selectingDeparture=false},selectingDeparture=true)
        return
    }
    var exchange by remember { mutableStateOf(false) }
    var show3d by remember { mutableStateOf(false) }
    // Withdrawn and unusable routes are not offered here; the shared-routes tab lists them with the reason.
    val offered=routes.filter { it.status==StoredRouteStatus.USABLE && it.route!=null && it.shared?.destinationId==state.destination }
    val selected=offered.firstOrNull { it.key==selectedId }
    val displayedRoute=selected?.route ?: state.route
    val accent=if(selected==null) Color(0xFF2166F3) else Color(0xFF16834A)
    if(exchange) {
        RouteExchangeScreen(model,state,onBack={exchange=false;routes=store.entries()},onSaved={
            routes=store.entries();selectedId=it;exchange=false
        })
        return
    }
    val destination=model.campus.destinations.firstOrNull { it.id==(selected?.shared?.destinationId ?: state.destination) }?.name ?: "목적지"
    var mapKey by remember { mutableIntStateOf(0) }
    var fullRoute by remember { mutableStateOf(false) }
    var overlayHeight by remember { mutableIntStateOf(0) }
    val overlayInset=with(LocalDensity.current) { overlayHeight.toDp() }
    Column(Modifier.fillMaxSize()) {
        Surface(color=Color.White) {
            Column(Modifier.padding(horizontal=16.dp,vertical=12.dp)) {
                Surface(shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,Color(0xFFE3E5E8))) {
                    Row(Modifier.fillMaxWidth().padding(start=14.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("●",color=Color(0xFF16834A))
                        Text(state.manualDepartureId?.let { id -> model.campus.destinations.firstOrNull { it.id==id }?.name } ?: "현재 위치",Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(" → ",color=Color.Gray)
                        Text(destination,Modifier.weight(1.5f),maxLines=1,overflow=TextOverflow.Ellipsis)
                        TextButton(onClick=model::dismissDeparture) { Text("닫기") }
                    }
                }
                Row {
                    TextButton(onClick={selectingDeparture=true}) { Text("출발지 변경") }
                    if(state.manualDepartureId!=null) TextButton(onClick=model::requestStart) { Text("현재 위치 사용") }
                }
                if(state.manualDepartureId!=null) Text("직접 선택한 출발지 · 미리보기 전용\n안내 시작 시 실제 현재 위치에서 다시 찾습니다.",style=MaterialTheme.typography.bodySmall)

            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(displayedRoute,mapKey) {
                CampusMapPanel(model.campus,displayedRoute,selected?.shared?.destinationId ?: state.destination,location.state,Modifier.fillMaxSize(),
                    onDestinationSelected={},onRequestLocation=location.requestPermission,onOpenLocationSettings=location.openSettings,
                    permissionDenied=location.denied,headingDegrees=location.headingDegrees,initiallyFollowing=!fullRoute && state.manualDepartureId==null,initially3d=show3d,on3dChanged={show3d=it},bottomOverlayInset=overlayInset,showSensors=showSensors,bleLayers=bleLayers)
            }
            if(state.planning) CircularProgressIndicator(Modifier.align(Alignment.Center))

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { overlayHeight=it.height }
                .padding(vertical=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                LazyRow(contentPadding=PaddingValues(horizontal=12.dp,vertical=6.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    item {
                        PreviewRouteCard("알고리즘 탐색 경로",state.route?.totalDistance,selected==null,Color(0xFF2166F3)) {
                            selectedId=null;model.clearMessage()
                        }
                    }
                    items(offered,key={it.key}) { stored ->
                        PreviewRouteCard(stored.title,stored.route?.geometricDistance,selected?.key==stored.key,Color(0xFF16834A)) {
                            selectedId=stored.key;model.clearMessage()
                        }
                    }
                    item {
                        OutlinedCard(onClick={exchange=true},modifier=Modifier.width(170.dp).height(104.dp).shadow(5.dp,RoundedCornerShape(24.dp)),shape=RoundedCornerShape(24.dp),colors=CardDefaults.outlinedCardColors(containerColor=Color.White)) {
                            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text("공유 경로 받기",color=Color(0xFF16834A),fontWeight=FontWeight.Bold)
                                Text("서버에서 경로 추가",style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                // RF-11: the faded marker on this map is the last known position; say so and when it was measured.
                // RF-51: before the first position there is no marker at all; say that it is still being found.
                val lastPosition=previewLocationLine(location.state,location.denied)
                if(state.message!=null || state.sharedStraightLine!=null || lastPosition!=null) {
                    Surface(Modifier.padding(horizontal=12.dp),shape=RoundedCornerShape(14.dp),color=MaterialTheme.colorScheme.surface) {
                        Column(Modifier.padding(10.dp)) {
                            SharedStartDirection(state,location.headingDegrees)
                            state.message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                            lastPosition?.let { Text(it,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                Button(onClick={
                    val shared=selected?.shared
                    if(shared==null) model.start() else model.startShared(shared)
                },enabled=!state.planning,
                    modifier=Modifier.padding(horizontal=12.dp).fillMaxWidth().heightIn(min=48.dp).shadow(5.dp,RoundedCornerShape(14.dp)),shape=RoundedCornerShape(14.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=accent)) { Text(if(selected==null) "안내 시작" else if(selected.shared?.polyline?.isNotEmpty()==true) "샛길 따라가기" else "공유 경로 안내 시작") }
                if(!state.planning && state.route==null) TextButton(onClick=model::requestStart,modifier=Modifier.fillMaxWidth()) { Text("현재 위치로 다시 찾기") }
            }
        }
    }
}

/**
 * The preview has no location line of its own. It gets one while the map shows the last known position instead of a
 * current one (RF-11), and while no position has been received yet and nothing is drawn (RF-51).
 */
fun previewLocationLine(state: kr.ac.campusroute.location.MapLocationState, denied: Boolean = false, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String? =
    if(state.lastKnown!=null || state.condition==kr.ac.campusroute.location.LocationCondition.WAITING) locationMessage(state,denied,zone) else null

@Composable
private fun PreviewRouteCard(title: String, metres: Double?, selected: Boolean, accent: Color, onClick: () -> Unit) {
    OutlinedCard(onClick=onClick,modifier=Modifier.width(198.dp).height(104.dp).shadow(5.dp,RoundedCornerShape(24.dp)),
        shape=RoundedCornerShape(24.dp),border=BorderStroke(if(selected) 2.dp else 1.dp,if(selected) accent else Color(0xFFE1E3E6)),
        colors=CardDefaults.outlinedCardColors(containerColor=Color.White)) {
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(title,color=if(selected) accent else Color.DarkGray,fontWeight=FontWeight.Bold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(metres?.let { "약 ${ceil(it/70).toInt().coerceAtLeast(1)}분" } ?: "경로 없음",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
            metres?.let { Text("${ceil(it).toInt()}m${if(selected) " · 선택됨" else ""}",style=MaterialTheme.typography.bodySmall) }
        }
    }
}
