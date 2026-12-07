package kr.ac.campusroute.ui.shared

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kr.ac.campusroute.sharing.*
import kr.ac.campusroute.ui.*
import kr.ac.campusroute.ui.map.*
import kotlin.math.ceil
import kotlin.math.roundToInt

@Composable
fun SharedRoutesScreen(model: CampusViewModel, state: CampusState, location: DeviceLocationBinding) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Text("충북대 캠퍼스",Modifier.padding(horizontal=20.dp,vertical=20.dp),
            style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        Row(Modifier.padding(horizontal=18.dp).fillMaxWidth()
            .background(MaterialTheme.colorScheme.secondaryContainer,RoundedCornerShape(28.dp))
            .selectableGroup().padding(5.dp)) {
            listOf("받은 경로","내가 기록한 경로").forEachIndexed { index,label ->
                Box(Modifier.weight(1f)
                    .background(if(section==index) MaterialTheme.colorScheme.surface else Color.Transparent,RoundedCornerShape(24.dp))
                    .selectable(selected=section==index,role=Role.Tab,onClick={section=index})
                    .heightIn(min=48.dp).padding(horizontal=8.dp,vertical=12.dp),contentAlignment=Alignment.Center) {
                    Text(label,style=MaterialTheme.typography.labelLarge,
                        fontWeight=if(section==index) FontWeight.Bold else FontWeight.Medium,
                        color=if(section==index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Box(Modifier.weight(1f)) {
            if(section==0) ReceivedRoutesScreen(model,state,location)
            else RouteExchangeScreen(model,state,onBack={section=0},onSaved={section=0},initiallyRecords=true,recordsOnly=true)
        }
    }
}

@Composable
private fun ReceivedRoutesScreen(model: CampusViewModel, state: CampusState, location: DeviceLocationBinding) {
    val context=LocalContext.current
    val store=remember(context,model.campus) { SharedRouteStore(context,model.campus) }
    // Every stored route with its state; one that cannot be used stays listed with the reason.
    var routes by remember { mutableStateOf(store.entries()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<StoredRoute?>(null) }
    var exchange by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var destinationFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val categoryStore=remember { RouteCategoryStore(context) }
    var categories by remember { mutableStateOf(categoryStore.read()) }
    var categoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val changeCategories: (RouteCategories)->Unit = { value -> categoryStore.write(value);categories=value }
    val scope=rememberCoroutineScope()
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch {
            busy=true; error=null
            try {
                val received=withContext(Dispatchers.IO) {
                    val bytes=context.contentResolver.openInputStream(uri)?.use { input ->
                        val output=java.io.ByteArrayOutputStream(); val buffer=ByteArray(8192)
                        while(true) { val size=input.read(buffer); if(size<0) break; require(output.size()+size<=256*1024) { "경로 파일이 너무 큽니다. 최대 256KB입니다." }; output.write(buffer,0,size) }
                        output.toByteArray()
                    } ?: throw IllegalStateException("파일을 열 수 없습니다.")
                    store.import(bytes.toString(Charsets.UTF_8))
                }
                routes=store.entries(); selectedId=received.id; model.clearMessage()
            } catch(e: CancellationException) { throw e }
              catch(e: Exception) { error=if(e is org.json.JSONException) "공유 경로 JSON 형식이 올바르지 않습니다." else e.message ?: "경로 파일을 가져오지 못했습니다." }
            finally { busy=false }
        }
    }
    if(exchange) {
        RouteExchangeScreen(model,state,onBack={exchange=false;routes=store.entries()},onSaved={selectedId=it;routes=store.entries();exchange=false})
        return
    }
    // Only a usable route opens; a withdrawn or unusable one stays in the list.
    val selected=routes.firstOrNull { it.key==selectedId && it.status==StoredRouteStatus.USABLE }
    Column(Modifier.fillMaxSize()) {
        val importFile = { picker.launch(arrayOf("application/json","text/plain","application/octet-stream")) }
        error?.let { Text(it,Modifier.padding(horizontal=18.dp),color=MaterialTheme.colorScheme.error) }
        if(selected==null) {
            // Stored routes are searched by the rules of the server list, so the same search works with no server.
            val categorized=routes.filter { item ->
                categoryFilter==null || if(categoryFilter==UNCATEGORIZED) categories.assignments[item.key]==null
                else categories.assignments[item.key]==categoryFilter
            }
            val entries=categorized.mapNotNull { it.searchEntry() }
            val here=remember(state.location) { model.validPosition() }
            // An entry that cannot be read has nothing to search by; it is listed last while no filter is set, so it can be removed.
            val rows=searchRoutes(entries,destinationFilter,query,here)+
                if(query.isBlank() && destinationFilter==null) categorized.filter { it.shared==null }.map { RouteSearchHit(it,null) } else emptyList()
            LazyColumn(Modifier.weight(1f),contentPadding=PaddingValues(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                item { Text("공유 경로",Modifier.padding(horizontal=18.dp,vertical=4.dp),
                    style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.Bold) }
                item { RouteCategoryControls(categories,categoryFilter,{categoryFilter=it},changeCategories) }
                if(routes.isEmpty()) {
                    item { SharedRouteEmptyCard(busy,importFile,{exchange=true}) }
                    item { SharedRouteStorageNote() }
                } else {
                    item { Row(Modifier.padding(horizontal=18.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Button(onClick=importFile,enabled=!busy,modifier=Modifier.weight(1f)) { Text(if(busy) "가져오는 중…" else "파일 가져오기") }
                        FilledTonalButton(onClick={exchange=true},enabled=!busy,modifier=Modifier.weight(1f)) { Text("서버에서 받기") }
                    } }
                    item {
                        RouteSearchControls(query,{query=it},destinationFilter,destinationFilter?.let(model.campus::destinationLabel),
                            destinationChoices(entries,model.campus::destinationLabel),{destinationFilter=it},Modifier.padding(horizontal=18.dp))
                    }
                    if(rows.isEmpty()) item { Text("조건에 맞는 경로가 없어요",Modifier.padding(horizontal=18.dp,vertical=8.dp)) }
                }
                items(rows,key={it.item.key}) { hit ->
                    val item=hit.item
                    val usable=item.status==StoredRouteStatus.USABLE
                    val route=item.route
                    Card(onClick={ if(usable) { selectedId=item.key; model.clearMessage() } },modifier=Modifier.fillMaxWidth().padding(horizontal=18.dp),
                        shape=RoundedCornerShape(28.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)) {
                        Column(Modifier.padding(22.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text(item.title + statusLabel(item.status),style=MaterialTheme.typography.titleMedium)
                            if(usable && route!=null) Text("공유받은 경로 · ${ceil(route.geometricDistance).toInt()}m"+
                                (if(item.shared?.polyline?.isNotEmpty()==true) " · 샛길 포함" else "")+
                                (hit.distanceMetres?.let { " · 출발점까지 ${it.roundToInt()}m" } ?: ""),color=Color(0xFF16834A))
                            else Text(item.reason ?: "사용할 수 없는 경로입니다.",color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)
                            if(item.status==StoredRouteStatus.MAP_CHANGED) Text("삭제한 뒤 ‘서버에서 경로 받기’로 다시 받아 주세요.",style=MaterialTheme.typography.bodySmall)
                            Text(listOfNotNull(item.shared?.startLabel?.takeIf { it.isNotBlank() },model.campus.destinationLabel(item.shared?.destinationId)).joinToString(" → "),style=MaterialTheme.typography.bodySmall)
                            RouteCategoryPicker(categories,item.key,changeCategories)
                            // A route that cannot be opened is kept until the user removes it here.
                            if(!usable) TextButton(onClick={pendingDelete=item},enabled=!busy) { Text("삭제") }
                        }
                    }
                }
            }
        } else {
            val shared=selected.shared!!
            val route=selected.route!!
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                TextButton(onClick={selectedId=null; model.clearMessage()}) { Text("목록으로") }
                TextButton(onClick={pendingDelete=selected},enabled=!busy) { Text("삭제") }
            }
            // A route with a stretch that is not on the map is a line to look at and follow, not a walkway route.
            RouteCategoryPicker(categories,selected.key,changeCategories)
            val detour=shared.polyline.isNotEmpty()
            Text(selected.title,Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.titleLarge)
            Text((if(detour) "샛길 포함 경로 · 경로 보기" else "공유받은 경로 · 미리보기")+" · ${ceil(route.geometricDistance).toInt()}m",Modifier.padding(horizontal=16.dp),color=Color(0xFF16834A))
            Text(listOfNotNull(shared.startLabel.takeIf { it.isNotBlank() }?.let { "출발: $it" },"도착: "+model.campus.destinationLabel(shared.destinationId)).joinToString(" → "),
                Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.bodySmall)
            if(shared.note.isNotBlank()) Text("통행 조건: ${shared.note}",Modifier.padding(horizontal=16.dp),style=MaterialTheme.typography.bodySmall)
            key(selected.key) {
                CampusMapPanel(model.campus,route,shared.destinationId,location.state,Modifier.weight(1f).fillMaxWidth(),{},location.requestPermission,location.openSettings,location.denied,location.headingDegrees,initiallyFollowing=false)
            }
            Column(Modifier.padding(16.dp)) {
                Text("지도의 초록 고리가 시작점, 초록 점이 끝점입니다. 경로 선 30m 이내에서는 그 지점부터 남은 구간만 안내하고, 멀리 있으면 시작점까지 먼저 안내합니다.",style=MaterialTheme.typography.bodySmall)
                if(detour) Text("관리자가 확인한 선을 따라갑니다. 선에서 벗어나면 이탈만 알리고 경로를 다시 계산하지 않습니다.",style=MaterialTheme.typography.bodySmall)
                SharedStartDirection(state,location.headingDegrees)
                state.message?.let { Text(it,color=MaterialTheme.colorScheme.error) }
                Button(onClick={model.startShared(shared)},enabled=selected.status==StoredRouteStatus.USABLE,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF16834A))) { Text(if(detour) "따라가기" else "이 공유 경로로 안내 시작") }
            }
        }
    }
    pendingDelete?.let { item -> AlertDialog(onDismissRequest={pendingDelete=null},title={Text("공유 경로 삭제")},text={Text("‘${item.title}’을 기기에서 삭제할까요?")},confirmButton={TextButton(onClick={
        scope.launch {
            busy=true
            try { withContext(Dispatchers.IO) { store.delete(item.key) }; routes=store.entries(); selectedId=null; model.clearMessage() }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) { error="경로를 삭제하지 못했습니다." }
            finally { busy=false; pendingDelete=null }
        }
    },enabled=!busy) { Text("삭제") }},dismissButton={TextButton(onClick={pendingDelete=null}) { Text("취소") }}) }
}

private fun statusLabel(status: StoredRouteStatus): String = when(status) {
    StoredRouteStatus.USABLE -> ""
    StoredRouteStatus.WITHDRAWN -> " · 철회됨"
    StoredRouteStatus.MAP_CHANGED -> " · 지도 변경으로 사용 불가"
    StoredRouteStatus.UNREADABLE -> " · 읽을 수 없음"
}
