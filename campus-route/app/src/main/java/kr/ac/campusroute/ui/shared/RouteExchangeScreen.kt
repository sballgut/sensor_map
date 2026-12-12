package kr.ac.campusroute.ui.shared

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.ui.map.CampusMapPanel
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import kr.ac.campusroute.location.projectWgs84
import kr.ac.campusroute.sharing.*
import kr.ac.campusroute.ui.*
import kotlin.math.roundToInt

private object RouteServerSession { var server=""; var token="" }
private const val OFFLINE_HINT=" 이미 저장한 경로는 ‘저장한 공유 경로’에서 서버 없이 찾아 쓸 수 있습니다."

@Composable
fun RouteExchangeScreen(model: CampusViewModel,state: CampusState,onBack:()->Unit,onSaved:(String)->Unit, initiallyRecords: Boolean = false, recordsOnly: Boolean = false) {
    val context=LocalContext.current
    val settings=remember { context.getSharedPreferences("route_server",0) }
    val records=remember { RecordingStore(context) }
    val shared=remember { SharedRouteStore(context,model.campus) }
    val scope=rememberCoroutineScope()
    var showConnection by remember { mutableStateOf(false) }
    var server by remember { mutableStateOf(settings.getString("url","http://100.105.34.119:8080")!!) }
    val tokenStore=remember { ServerTokenStore(context) }
    var token by remember { mutableStateOf("") }
    var tokenDialog by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf("") }
    var saveToken by remember { mutableStateOf(true) }
    var tokenError by remember { mutableStateOf<String?>(null) }
    fun openTokenDialog() { tokenDraft=token;tokenError=null;tokenDialog=true }
    var tokenNotice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(server) {
        tokenNotice=null
        token=try { tokenStore.load(server) ?: if(RouteServerSession.server==server.trim().trimEnd('/')) RouteServerSession.token else "" }
            catch(e: Exception) { tokenNotice="저장한 토큰을 불러오지 못했습니다. 다시 입력해 주세요."; "" }
    }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var rows by remember { mutableStateOf(records.all()) }
    var catalog by remember { mutableStateOf<RouteCatalog?>(null) }
    var query by remember { mutableStateOf("") }
    var destinationFilter by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableIntStateOf(if(initiallyRecords) 1 else 0) }
    var submitting by remember { mutableStateOf<JsonObject?>(null) }
    var withdrawing by remember { mutableStateOf<String?>(null) }
    var withdrawReason by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<String?>(null) }
    var segmentIndex by remember { mutableIntStateOf(0) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    val active by RouteRecordingService.active.collectAsState()
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { message=if(it) "연결 권한 허용됨 · 작업 버튼을 다시 눌러 주세요" else "로컬 네트워크 권한이 필요합니다" }
    fun ready(): Boolean {
        if(token.isBlank()) { openTokenDialog();return false }
        if(Build.VERSION.SDK_INT>=37 && context.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK")!=PackageManager.PERMISSION_GRANTED) {
            permission.launch("android.permission.ACCESS_LOCAL_NETWORK");return false
        }
        return true
    }
    fun operation(block: suspend ()->Unit) {
        if(busy) return
        scope.launch {
            busy=true;message=null
            try { block() } catch(e: CancellationException) { throw e }
            catch(e: Exception) { message=if(e is java.io.IOException) "팀 서버에 연결할 수 없습니다. 저장된 상태를 표시합니다." else if(e is RouteServerException) e.message else "요청을 완료하지 못했습니다. 서버 설정과 응답을 확인하세요." }
            finally { busy=false;rows=records.all() }
        }
    }
    fun client(): RouteServerClient {
        val c=RouteServerClient(server,token)
        settings.edit().putString("url",c.base).apply();RouteServerSession.server=c.base;RouteServerSession.token=token
        return c
    }
    LaunchedEffect(tab,token,server) {
        if(tab==1 && token.isNotBlank() && !busy && (Build.VERSION.SDK_INT<37 || context.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK")==PackageManager.PERMISSION_GRANTED)) {
            operation { val c=client();message=withContext(Dispatchers.IO) { records.resendPendingAndRefresh(c) } }
        }
    }
    val entries=catalog?.routes.orEmpty().map { it.searchEntry() }
    val here=remember(state.location) { model.validPosition() }
    val list=searchRoutes(entries,destinationFilter,query,here)
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=18.dp,end=18.dp,bottom=16.dp),
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        item(key="controls") {
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(!recordsOnly) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            Text("서버 · 내 기록",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
            TextButton(onClick=onBack,enabled=!busy) { Text("‹ 저장한 공유 경로",style=MaterialTheme.typography.labelMedium) }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick={showConnection=!showConnection}) { Text(if(showConnection) "서버 설정 접기 ⌃" else "서버 설정 ⌄") }
            TextButton(enabled=!busy,onClick={openTokenDialog()}) { Text(if(token.isBlank()) "토큰 설정" else "토큰 설정 · 입력됨",style=MaterialTheme.typography.labelMedium) }
        }
        if(showConnection) Surface(shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("팀 서버 주소",style=MaterialTheme.typography.labelLarge,fontWeight=FontWeight.Bold)
                    TextButton(enabled=!busy,onClick={openTokenDialog()}) { Text(if(token.isBlank()) "토큰 설정" else "토큰 설정 · 입력됨",style=MaterialTheme.typography.labelMedium) }
                }
                TextField(server,{token="";server=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(16.dp),textStyle=MaterialTheme.typography.bodyMedium,
                    colors=TextFieldDefaults.colors(focusedContainerColor=MaterialTheme.colorScheme.background,
                        unfocusedContainerColor=MaterialTheme.colorScheme.background,
                        focusedIndicatorColor=Color.Transparent,unfocusedIndicatorColor=Color.Transparent,disabledIndicatorColor=Color.Transparent))
                tokenNotice?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
                Text("휴대폰도 Tailscale 연결이 필요합니다. 관리자 토큰은 넣지 마세요.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if(!recordsOnly) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            FilterChip(selected=tab==0,onClick={tab=0},enabled=!busy,label={Text("서버 경로",style=MaterialTheme.typography.labelMedium)},shape=RoundedCornerShape(24.dp),border=null)
            TextButton(onClick={tab=1;rows=records.all()},enabled=!busy) { Text("내 이동 기록",style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.weight(1f))
            TextButton(enabled=!busy,onClick={if(ready()) operation {
                try {
                    val c=client();val value=withContext(Dispatchers.IO) { c.catalog() }
                    withContext(Dispatchers.IO) { shared.markWithdrawn(value.withdrawn) }
                    catalog=value;showConnection=false;message="공개 경로 ${value.routes.size}개 · 철회 상태 갱신됨"
                } catch(e: CancellationException) { throw e }
                catch(e: Exception) {
                    // A list from an earlier fetch is not kept once the server cannot be read: its rows are not on the phone.
                    catalog=null
                    throw IllegalStateException((if(e is java.io.IOException) "팀 서버에 연결할 수 없습니다." else e.message ?: "목록을 받지 못했습니다.")+OFFLINE_HINT)
                }
            }}) { Text("↻ 목록 새로고침",style=MaterialTheme.typography.labelMedium) }
        }
        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
        }
        }
        if(tab==0) {
            // The search rules of the server list: destination by exact ID, a word in the name or the start label,
            // nearest start first with a valid position and by name without one. Nothing of this is sent to the server.
            item(key="search") { RouteSearchControls(query,{query=it},destinationFilter,destinationFilter?.let(model.campus::destinationLabel),
                destinationChoices(entries,model.campus::destinationLabel),{destinationFilter=it}) }
            if(catalog==null) item(key="offline") { Surface(shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Text("저장하면 오프라인에서도",style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.Bold)
                    Text("서버 목록을 받아 원하는 경로를 기기에 저장하세요. 저장 후에는 오프라인으로 안내할 수 있습니다. 서버에 연결되지 않으면 이미 저장한 경로만 쓸 수 있습니다.",
                        style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            }
            else if(list.isEmpty()) item(key="empty") { Text("조건에 맞는 경로 없음",Modifier.padding(12.dp)) }
                items(list,key={"route:"+it.item.id}) { hit ->
                    val r=hit.item
                    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)) { Column(Modifier.padding(20.dp)) {
                        Text(r.title,style=MaterialTheme.typography.titleMedium)
                        Text("${r.startLabel} → ${model.campus.destinationLabel(r.destinationId)}")
                        Text("${r.length.roundToInt()}m · ${if(r.kind=="polyline") "샛길 포함" else "지도 보행로"}"+(hit.distanceMetres?.let { " · 출발점까지 ${it.roundToInt()}m" } ?: ""))
                        val compatible=r.kind!="graph" || r.mapVersion==model.campus.version
                        TextButton(enabled=!busy && compatible,onClick={if(ready()) operation {
                            val c=client()
                            val route=try {
                                withContext(Dispatchers.IO) {
                                    val decoded=ServerRouteCodec.detail(c.detail(r.id),model.campus)
                                    require(decoded.id==r.id) { "요청한 경로와 응답이 다릅니다." }
                                    shared.save(decoded);decoded
                                }
                            } catch(e: java.io.IOException) {
                                // Without the server the rows of the list cannot be fetched, so they are not offered.
                                catalog=null
                                throw IllegalStateException("팀 서버에 연결할 수 없어 받지 못했습니다."+OFFLINE_HINT)
                            }
                            message="기기에 저장됨";onSaved(route.id)
                        }}) { Text(if(compatible) "받아서 저장" else "지도 묶음 업데이트 필요") }
                    } }
                }
        } else {
            item(key="record-info") { Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(enabled=!busy,onClick={if(ready()) operation { val c=client();message=withContext(Dispatchers.IO) { records.resendPendingAndRefresh(c) } }}) { Text("내 제출 새로고침") }
            if(rows.isEmpty()) Text("아직 저장한 경로가 없어요. 지도에서 공유 경로 만들기로 기록한 뒤 종료하면 여기에 표시됩니다.",Modifier.padding(vertical=16.dp))
            Text("실제 GPS 이동 기록만 제출합니다. 서버 접수와 관리자 공개는 별개입니다.",style=MaterialTheme.typography.bodySmall)
            } }
                items(rows,key={"record:"+it["body"].asJsonObject["client_submission_id"].asString}) { row ->
                    val body=row["body"].asJsonObject;val id=body["client_submission_id"].asString
                    val status=row["state"].asString
                    Card(Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surface)) { Column(Modifier.padding(20.dp)) {
                        Text(body["title"].asString,style=MaterialTheme.typography.titleMedium)
                        val label=when(status) { "recording" -> if(active==id) "기록 중" else "중단된 기록"; "submitted" -> "서버 제출됨 · ${submissionLabel(row["status"]?.asString)}"; "unknown" -> "응답 미확인 · 같은 내용으로 재전송 가능"; "rejected" -> "서버 형식 거부"; "queued" -> "제출 대기"; else -> "기기에 보관 중" }
                        Text("GPS ${body.getAsJsonArray("position_estimates").size()}점 · $label")
                        val detail=row.getAsJsonObject("submission_status")
                        if(row["server_unknown"]?.asBoolean==true) Text("서버에 없음 · 기기 기록은 유지됩니다.",style=MaterialTheme.typography.bodySmall)
                        detail?.get("reason")?.takeUnless { it.isJsonNull || it.asString.isBlank() }?.let { Text("사유: "+it.asString,style=MaterialTheme.typography.bodySmall) }
                        if(row.has("candidate_id")) Text(when {
                            row["status"]?.asString=="withdrawn" -> "철회됨 · 다시 제출할 수 없습니다."
                            row["server_unknown"]?.asBoolean==true -> "공개 여부 미확인 · 이전 상태 보관 중"
                            detail==null -> "공개 여부 미확인"
                            detail.get("route")?.takeUnless { it.isJsonNull }?.asJsonObject?.get("status")?.asString=="active" -> "공개 중"
                            else -> "공개 중 아님"
                        },style=MaterialTheme.typography.bodySmall)
                        row["checked_ms"]?.let { Text("마지막 확인 · "+java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT).format(java.util.Date(it.asLong)),style=MaterialTheme.typography.labelSmall) }
                        Row {
                            TextButton(enabled=!busy && active!=id && !row.has("candidate_id") && status!="rejected",onClick={
                                if(status=="recording") records.mark(id,"ready")
                                if(recordsOnly && token.isBlank()) showConnection=true
                                submitting=records.read(id);segmentIndex=0;title=body["title"].asString;description=body["description"].asString
                            }) { Text("검토·제출") }
                            if(row.has("candidate_id")) TextButton(enabled=!busy,onClick={if(ready()) operation {
                                val c=client();message=withContext(Dispatchers.IO) { records.refreshStatuses(c,listOf(id)) }
                            }}) { Text("상태 확인") }
                        }
                        Row {
                            if(row.has("candidate_id") && row["status"]?.asString!="withdrawn") TextButton(enabled=!busy,onClick={withdrawing=id;withdrawReason="";message=null}) { Text("제출 철회",color=MaterialTheme.colorScheme.error) }
                            TextButton(enabled=!busy && active!=id,onClick={deleting=id}) { Text("기기에서 삭제") }
                        }
                    } }
                }
        }
    }
    submitting?.let { row ->
        val frozen=row.has("server")
        AlertDialog(onDismissRequest={if(!busy) submitting=null},title={Text("이동 기록 서버 제출")},text={Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState())) {
            val segments=row["body"].asJsonObject.getAsJsonArray("position_estimates").groupBy { it.asJsonObject["segment"].asInt }.values.toList()
            if(segments.isNotEmpty()) {
                val points=segments[segmentIndex.coerceIn(0,segments.lastIndex)].mapIndexed { i,v ->
                    val p=v.asJsonObject;val lat=p["latitude"].asDouble;val lon=p["longitude"].asDouble
                    Node("record-$i",projectWgs84(lat,lon,model.campus.originLatitude,model.campus.originLongitude),"기록점",lat,lon)
                }
                Text("기록 구간 ${segmentIndex+1}/${segments.size} · 끊긴 구간은 연결하지 않습니다",style=MaterialTheme.typography.bodySmall)
                if(points.size>=2) CampusMapPanel(model.campus,Route(points,points.zipWithNext().sumOf { (a,b)->a.position.distance(b.position) }),null,
                    kr.ac.campusroute.location.MapLocationState(kr.ac.campusroute.location.LocationCondition.WAITING),Modifier.fillMaxWidth().height(160.dp),{}, {}, {},initiallyFollowing=false)
                if(segments.size>1) TextButton(onClick={segmentIndex=(segmentIndex+1)%segments.size}) { Text("다음 기록 구간") }
            }
            message?.let { Text(it,color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall) }
            OutlinedTextField(title,{title=it.take(100)},label={Text("경로 이름")},enabled=!frozen && !busy)
            OutlinedTextField(description,{description=it.take(10000)},label={Text("설명")},enabled=!frozen && !busy,maxLines=4)
            Text("저장된 GPS 위치·시각·정확도·목적지가 팀 서버에 전송됩니다. 관리자가 검토·공개해야 다른 사용자가 받을 수 있습니다. 재전송은 처음 제출한 내용과 ID를 유지합니다.",style=MaterialTheme.typography.bodySmall)
        }},confirmButton={TextButton(enabled=!busy,onClick={if(ready()) operation {
            val c=client();val id=row["body"].asJsonObject["client_submission_id"].asString
            val receipt=withContext(Dispatchers.IO) { records.send(id,c,title.trim(),description) }
            message=receipt
            submitting=null
            android.widget.Toast.makeText(context,receipt,android.widget.Toast.LENGTH_LONG).show()
            onBack()
        }}) { Text("동의하고 제출") }},dismissButton={TextButton(enabled=!busy,onClick={submitting=null}) { Text("취소") }})
    }
    withdrawing?.let { id -> AlertDialog(onDismissRequest={if(!busy) withdrawing=null},title={Text("제출을 철회할까요?")},text={Column {
        Text("철회는 되돌릴 수 없고 공개 경로도 내려갑니다. 기기 기록은 남으며 서버의 위치 기록점은 철회 후 30일 뒤 삭제됩니다.")
        OutlinedTextField(withdrawReason,{withdrawReason=it.take(2000)},label={Text("사유 (선택)")},enabled=!busy,maxLines=3)
        message?.let { Text(it,style=MaterialTheme.typography.bodySmall) }
    }},confirmButton={TextButton(enabled=!busy,onClick={if(ready()) operation {
        val c=client()
        withContext(Dispatchers.IO) { records.withdraw(id,c,withdrawReason)?.let { shared.markWithdrawn(setOf(it)) } }
        withdrawing=null;message="제출을 철회했습니다. 기기 기록은 보관됩니다."
    }}) { Text("철회") }},dismissButton={TextButton(enabled=!busy,onClick={withdrawing=null}) { Text("취소") }}) }
    deleting?.let { id -> AlertDialog(onDismissRequest={deleting=null},title={Text("기기 기록 삭제")},text={Text("기기의 기록만 삭제합니다. 이미 제출한 서버 기록이나 공개 경로는 삭제되지 않습니다.")},confirmButton={TextButton(onClick={operation { withContext(Dispatchers.IO) { records.delete(id) };deleting=null }},enabled=!busy) { Text("삭제") }},dismissButton={TextButton(onClick={deleting=null}) { Text("취소") }}) }
    if(tokenDialog) AlertDialog(onDismissRequest={tokenDialog=false;tokenDraft=""},
        title={Text("서버 토큰 설정")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(server,style=MaterialTheme.typography.bodySmall)
            OutlinedTextField(tokenDraft,{tokenDraft=it;tokenError=null},label={Text("APP_TOKEN")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
            Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(checked=saveToken,onCheckedChange={saveToken=it})
                Text("이 폰에 암호화하여 저장",style=MaterialTheme.typography.bodyMedium)
            }
            Text("저장하면 다음에도 자동으로 불러옵니다. 관리자 토큰은 입력하지 마세요.",style=MaterialTheme.typography.bodySmall)
            tokenError?.let {Text(it,color=MaterialTheme.colorScheme.error)}
            TextButton(onClick={
                try {
                    tokenStore.delete(server);token="";tokenDraft="";RouteServerSession.token="";RouteServerSession.server=""
                    tokenNotice="저장한 토큰을 삭제했어요.";tokenDialog=false
                } catch(e: Exception) {tokenError="토큰 삭제 실패 · 서버 주소를 확인하세요."}
            }) { Text("저장 토큰 삭제") }
        }},
        confirmButton={TextButton(enabled=tokenDraft.isNotBlank(),onClick={
            try {
                val c=RouteServerClient(server,tokenDraft.trim())
                if(saveToken) tokenStore.save(c.base,tokenDraft.trim()) else tokenStore.delete(c.base)
                token=tokenDraft.trim();RouteServerSession.server=c.base;RouteServerSession.token=token
                settings.edit().putString("url",c.base).apply()
                tokenNotice=if(saveToken) "토큰을 저장했어요." else "이번 실행에서만 사용합니다."
                tokenDraft="";tokenDialog=false
            } catch(e: Exception) {tokenError="설정 실패 · 서버 주소와 토큰을 확인하세요."}
        }) {Text(if(saveToken) "저장하고 적용" else "적용")}},
        dismissButton={TextButton(onClick={tokenDialog=false;tokenDraft=""}) {Text("취소")}})

}

internal fun submissionLabel(status: String?) = when(status) {
    "submitted" -> "접수됨"; "under_review" -> "검토 중"; "approved" -> "승인됨"; "rejected" -> "거절됨"; "published" -> "공개됨"; "withdrawn" -> "철회됨"; else -> "상태 미확인"
}
