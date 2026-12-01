package kr.ac.campusroute.ui.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalContext
import kr.ac.campusroute.sharing.SharedRouteStore
import kr.ac.campusroute.sharing.resolve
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
import kotlin.math.ceil

/** Route geometry is calculated before guidance; preview never advances the user. */
@Composable
fun RoutePreviewScreen(model: CampusViewModel, state: CampusState, location: DeviceLocationBinding) {
    val context=LocalContext.current
    val store=remember(context,model.campus) { SharedRouteStore(context,model.campus) }
    var routes by remember { mutableStateOf(store.read()) }
    var selectedId by remember(state.destination) { mutableStateOf<String?>(null) }
    var exchange by remember { mutableStateOf(false) }
    var show3d by remember { mutableStateOf(false) }
    val selected=routes.firstOrNull { it.id==selectedId && it.destinationId==state.destination && it.id !in store.withdrawn() }
    val displayedRoute=remember(selected,state.route) { selected?.resolve(model.campus) ?: state.route }
    val accent=if(selected==null) Color(0xFF2166F3) else Color(0xFF16834A)
    if(exchange) {
        RouteExchangeScreen(model,state,onBack={exchange=false;routes=store.read()},onSaved={
            routes=store.read();selectedId=it;exchange=false
        })
        return
    }
    val destination=model.campus.destinations.firstOrNull { it.id==(selected?.destinationId ?: state.destination) }?.name ?: "목적지"
    var mapKey by remember { mutableIntStateOf(0) }
    var fullRoute by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Surface(color=Color.White) {
            Column(Modifier.padding(horizontal=16.dp,vertical=12.dp)) {
                Surface(shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,Color(0xFFE3E5E8))) {
                    Row(Modifier.fillMaxWidth().padding(start=14.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("●",color=Color(0xFF16834A))
                        Text(" 현재 위치",Modifier.weight(1f),maxLines=1)
                        Text(" → ",color=Color.Gray)
                        Text(destination,Modifier.weight(1.5f),maxLines=1,overflow=TextOverflow.Ellipsis)
                        TextButton(onClick=model::dismissDeparture) { Text("닫기") }
                    }
                }

            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            key(displayedRoute,mapKey) {
                CampusMapPanel(model.campus,displayedRoute,selected?.destinationId ?: state.destination,location.state,Modifier.fillMaxSize(),
                    onDestinationSelected={},onRequestLocation=location.requestPermission,onOpenLocationSettings=location.openSettings,
                    permissionDenied=location.denied,headingDegrees=location.headingDegrees,initiallyFollowing=!fullRoute,initially3d=show3d,on3dChanged={show3d=it})
            }
            if(state.planning) CircularProgressIndicator(Modifier.align(Alignment.Center))

        }
        Surface(color=Color.White,shadowElevation=8.dp) {
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                LazyRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    item {
                        PreviewRouteCard("알고리즘 탐색 경로",state.route?.totalDistance,selected==null,Color(0xFF2166F3)) {
                            selectedId=null;model.clearMessage()
                        }
                    }
                    items(routes.filter { it.destinationId==state.destination && it.id !in store.withdrawn() },key={it.id}) { shared ->
                        PreviewRouteCard(shared.title,shared.resolve(model.campus).geometricDistance,selected?.id==shared.id,Color(0xFF16834A)) {
                            selectedId=shared.id;model.clearMessage()
                        }
                    }
                    item {
                        OutlinedCard(onClick={exchange=true},modifier=Modifier.width(180.dp).heightIn(min=118.dp),shape=RoundedCornerShape(18.dp)) {
                            Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text("공유 경로 받기",color=Color(0xFF16834A),fontWeight=FontWeight.Bold)
                                Text("서버에서 경로 추가",style=MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                state.message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                Button(onClick={
                    if(selected==null) model.start() else model.startShared(selected)
                },enabled=!state.planning,
                    modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(14.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=accent)) { Text(if(selected==null) "안내 시작" else "공유 경로 안내 시작") }
                if(!state.planning && state.route==null) TextButton(onClick=model::requestStart,modifier=Modifier.fillMaxWidth()) { Text("현재 위치로 다시 찾기") }
            }
        }
    }
}

@Composable
private fun PreviewRouteCard(title: String, metres: Double?, selected: Boolean, accent: Color, onClick: () -> Unit) {
    OutlinedCard(onClick=onClick,modifier=Modifier.width(220.dp).heightIn(min=156.dp),
        shape=RoundedCornerShape(24.dp),border=BorderStroke(if(selected) 2.dp else 1.dp,if(selected) accent else Color(0xFFE1E3E6)),
        colors=CardDefaults.outlinedCardColors(containerColor=Color.White)) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Text(title,color=if(selected) accent else Color.DarkGray,fontWeight=FontWeight.Bold,maxLines=2,overflow=TextOverflow.Ellipsis)
            Text(metres?.let { "약 ${ceil(it/70).toInt().coerceAtLeast(1)}분" } ?: "경로 없음",style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold)
            metres?.let { Text("${ceil(it).toInt()}m${if(selected) " · 선택됨" else ""}",style=MaterialTheme.typography.bodySmall) }
        }
    }
}
