package kr.ac.campusroute

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kr.ac.campusroute.ui.shared.SharedRoutesScreen
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import kr.ac.campusroute.ui.CampusViewModel
import kr.ac.campusroute.ui.map.CampusBottomTabs
import kr.ac.campusroute.ui.map.CampusPalette
import kr.ac.campusroute.ui.map.PaletteSheet
import kr.ac.campusroute.ui.map.HomeScreen
import kr.ac.campusroute.ui.map.DepartureDialog
import kr.ac.campusroute.ui.map.DestinationSearchScreen
import kr.ac.campusroute.ui.map.rememberDeviceLocation
import kr.ac.campusroute.ui.navigation.NavigationScreen
import kr.ac.campusroute.ble.BleRoutePanel
import kr.ac.campusroute.ui.shared.RouteRecordBar
import kr.ac.campusroute.sharing.RouteRecordingService
import kr.ac.campusroute.sharing.SharedRouteStore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance = remember { getSharedPreferences("appearance", MODE_PRIVATE) }
            var paletteId by rememberSaveable { mutableStateOf(appearance.getString("palette", "mint") ?: "mint") }
            val palette = CampusPalette.entries.firstOrNull { it.id == paletteId } ?: CampusPalette.MINT
            var choosingPalette by rememberSaveable { mutableStateOf(false) }
            var showSensors by rememberSaveable { mutableStateOf(false) }
            var coverageVisible by rememberSaveable { mutableStateOf(false) }
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF2166F3), background = palette.background, surface = Color.White, secondaryContainer = palette.selected, onSecondaryContainer = Color(0xFF303030), surfaceVariant = palette.background, onSurfaceVariant = Color(0xFF555555))) {
                val app = application as CampusApplication
                var release by remember { mutableStateOf(app.releases.activeDirectory()) }
                val lab = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
                ) { release = app.releases.activeDirectory() }
                val model: CampusViewModel = viewModel(key = "campus/${release?.name}", factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        val campus = app.campus(release)
                        // Withdrawn routes are refused when guidance starts, not only by the screens that list them.
                        val received = SharedRouteStore(applicationContext, campus)
                        return CampusViewModel(campus, withdrawnRouteIds = { received.withdrawn() }, setGuidanceActive = app.releases::setGuidanceActive) as T
                    }
                })
                val state by model.state.collectAsStateWithLifecycle()
                // RF-26: one background check per app start; it is asked again when guidance ends, because a
                // newer bundle is never installed during guidance (RF-29).
                val guiding = state.navigating && !state.arrived
                LaunchedEffect(guiding) { if (!guiding) app.mapUpdate.trigger() }
                val installedBundle by app.mapUpdate.installed.collectAsStateWithLifecycle()
                LaunchedEffect(installedBundle) {
                    val active = app.releases.activeDirectory()
                    if (installedBundle != null && active?.name != release?.name) {
                        release = active
                        android.widget.Toast.makeText(this@MainActivity, "새 지도 묶음을 받아 적용했습니다 · $installedBundle", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                LaunchedEffect(state.navigating,state.arrived) {
                    if ((!state.navigating || state.arrived) && RouteRecordingService.active.value!=null)
                        startService(android.content.Intent(this@MainActivity,RouteRecordingService::class.java).setAction(RouteRecordingService.STOP))
                }
                val location = rememberDeviceLocation()
                LaunchedEffect(model, location.state) { model.updateLocation(location.state) }
                val displayLocation=location.copy(state=kr.ac.campusroute.location.displayLocation(state.location,android.os.SystemClock.elapsedRealtime()),headingDegrees=location.headingDegrees.takeIf { state.location.canFollow })
                val bleLayers=kr.ac.campusroute.ui.map.BleMapLayers(true,coverageVisible,{ coverageVisible=!coverageVisible },kr.ac.campusroute.ui.map.rememberBleComparison())
                var tab by rememberSaveable { mutableIntStateOf(0) }
                var searching by rememberSaveable { mutableStateOf(false) }
                var creatingRoute by rememberSaveable { mutableStateOf(false) }
                var createDialog by remember { mutableStateOf(false) }
                var myRecords by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(searching,state.departureDialog,state.navigating) {
                    if(!searching && !state.departureDialog && !state.navigating) creatingRoute=false
                }
                BackHandler(myRecords) { myRecords=false }
                if(createDialog) AlertDialog(onDismissRequest={createDialog=false},title={Text("공유 경로 만들기")},
                    text={Text("목적지를 고르고 안내를 시작한 뒤 기록에 동의하면, 실제 걸어간 GPS 경로를 저장합니다. 기록을 마치면 내 이동 기록에서 확인하고 서버에 제출할 수 있어요. 공개는 관리자 승인 후 진행됩니다.")},
                    confirmButton={TextButton(onClick={
                        createDialog=false;creatingRoute=true
                        if(state.destination!=null) model.requestStart() else searching=true
                    }) { Text(if(state.destination!=null) "이 목적지로 만들기" else "목적지 선택") }},
                    dismissButton={TextButton(onClick={createDialog=false;myRecords=true}) { Text("내 기록 확인·제출") }})
                BackHandler(state.navigating) { if (state.mapPreview) model.toggleMap() else model.end() }
                BackHandler(state.departureDialog) { model.dismissDeparture() }
                if (choosingPalette) PaletteSheet(palette, onDismiss={ choosingPalette=false }, onSelect={
                    paletteId=it.id
                    appearance.edit().putString("palette", it.id).apply()
                })
                Surface(Modifier.fillMaxSize(), color=palette.background) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        // A newly installed map replaces the model; screens start over on it rather than keep the old map.
                        key(model) {
                        if(myRecords) kr.ac.campusroute.ui.shared.RouteExchangeScreen(model,state,
                            onBack={myRecords=false},onSaved={myRecords=false;tab=1},initiallyRecords=true)
                        else if (state.navigating) NavigationScreen(model,state,displayLocation) {
                            RouteRecordBar(model,state,creatingRoute,release?.name) { creatingRoute=false }
                            HorizontalDivider(Modifier.padding(horizontal=12.dp))
                            BleRoutePanel(model,state)
                        }
                        else if (state.departureDialog) kr.ac.campusroute.ui.map.RoutePreviewScreen(model,state,displayLocation,showSensors,bleLayers=bleLayers)
                        else if (searching) DestinationSearchScreen(model, onBack={ searching=false;creatingRoute=false }, onSelected={
                            searching=false
                            model.select(it)
                            model.requestStart()
                        })
                        else Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if(tab==0) HomeScreen(model,state,displayLocation,showSensors=showSensors,onSearch={ searching=true },onAppearance={ choosingPalette=true },bleLayers=bleLayers)
                                else SharedRoutesScreen(model,state,displayLocation)
                            }
                            CampusBottomTabs(tab) { tab=it; model.clearMessage() }
                        }
                        }
                        if(!myRecords && !searching && !state.navigating && (tab==0 || state.departureDialog)) {
                            var expanded by remember { mutableStateOf(false) }
                            fun openLab(update: Boolean) {
                                expanded = false
                                lab.launch(android.content.Intent(this@MainActivity, com.example.sensorae.MainActivity::class.java)
                                    .putExtra("show_collection", true).putExtra("campus_home", true)
                                    .putExtra("map_update", update))
                            }
                            BackHandler(expanded) { expanded=false }
                            Column(
                                Modifier.align(Alignment.TopEnd).padding(end=12.dp,top=if(state.departureDialog) 92.dp else 140.dp),
                                horizontalAlignment=Alignment.End
                            ) {
                                Surface(onClick={ expanded=!expanded }, shape=RoundedCornerShape(16.dp), shadowElevation=3.dp,
                                    color=palette.selected,
                                    modifier=Modifier.size(48.dp).semantics { contentDescription=if(expanded) "지도 작업 메뉴 닫기" else "지도 작업 메뉴 열기" }) {
                                    Box(contentAlignment=Alignment.Center) { Text(if(expanded) "×" else "＋",style=MaterialTheme.typography.headlineSmall) }
                                }
                                if(expanded) Surface(modifier=Modifier.padding(top=8.dp).width(176.dp),
                                    shape=RoundedCornerShape(18.dp),shadowElevation=7.dp,
                                    border=BorderStroke(1.dp,palette.selected),color=MaterialTheme.colorScheme.surface) {
                                    Column(Modifier.verticalScroll(rememberScrollState()).padding(7.dp)) {
                                        Text("지도 도구",Modifier.padding(start=10.dp,top=6.dp,bottom=7.dp),style=MaterialTheme.typography.labelSmall)
                                        MapAction("↱","공유 경로 만들기",palette.background) { expanded=false;createDialog=true }
                                        MapAction(if(showSensors) "⊘" else "◎",if(showSensors) "센서 표시 끄기" else "센서 표시") { expanded=false;showSensors=!showSensors }
                                        MapAction("∿","센서 수집") { openLab(false) }
                                        MapAction("↻","지도 업데이트") { openLab(true) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MapAction(icon: String, label: String, background: Color=Color.Transparent, onClick: () -> Unit) {
    Surface(onClick=onClick, shape=RoundedCornerShape(10.dp),color=background) {
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(horizontal=10.dp),
            horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(icon,Modifier.width(20.dp),style=MaterialTheme.typography.titleLarge)
            Text(label,style=MaterialTheme.typography.labelLarge)
        }
    }
}
