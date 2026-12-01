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
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import androidx.lifecycle.viewmodel.compose.viewModel
import kr.ac.campusroute.data.repository.AssetCampusRepository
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appearance = remember { getSharedPreferences("appearance", MODE_PRIVATE) }
            var paletteId by rememberSaveable { mutableStateOf(appearance.getString("palette", "mint") ?: "mint") }
            val palette = CampusPalette.entries.firstOrNull { it.id == paletteId } ?: CampusPalette.MINT
            var choosingPalette by rememberSaveable { mutableStateOf(false) }
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF2166F3), background = palette.background, surface = Color.White, secondaryContainer = palette.selected, onSecondaryContainer = Color(0xFF303030), surfaceVariant = palette.background, onSurfaceVariant = Color(0xFF555555))) {
                val model: CampusViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = CampusViewModel(AssetCampusRepository(assets).load()) as T
                })
                val state by model.state.collectAsStateWithLifecycle()
                LaunchedEffect(state.navigating,state.arrived) {
                    if ((!state.navigating || state.arrived) && RouteRecordingService.active.value!=null)
                        startService(android.content.Intent(this@MainActivity,RouteRecordingService::class.java).setAction(RouteRecordingService.STOP))
                }
                val location = rememberDeviceLocation()
                LaunchedEffect(location.state) { model.updateLocation(location.state) }
                val displayLocation=location.copy(state=state.location,headingDegrees=location.headingDegrees.takeIf { state.location.canFollow })
                var tab by rememberSaveable { mutableIntStateOf(0) }
                var searching by rememberSaveable { mutableStateOf(false) }
                BackHandler(state.navigating) { if (state.mapPreview) model.toggleMap() else model.end() }
                DepartureDialog(model,state) { tab=1; model.clearMessage() }
                if (choosingPalette) PaletteSheet(palette, onDismiss={ choosingPalette=false }, onSelect={
                    paletteId=it.id
                    appearance.edit().putString("palette", it.id).apply()
                })
                Surface(Modifier.fillMaxSize(), color=palette.background) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        if (state.navigating) Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if (!state.mapPreview) NavigationScreen(model, state, displayLocation.headingDegrees)
                                else HomeScreen(model, state, displayLocation)
                            }
                            RouteRecordBar(model, state)
                            BleRoutePanel(model, state)
                        }
                        else if (searching) DestinationSearchScreen(model, onBack={ searching=false }, onSelected={
                            searching=false
                            model.select(it)
                            model.requestStart()
                        })
                        else Column(Modifier.fillMaxSize()) {
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                if(tab==0) HomeScreen(model,state,displayLocation,onSearch={ searching=true },onAppearance={ choosingPalette=true })
                                else SharedRoutesScreen(model,state,displayLocation)
                            }
                            CampusBottomTabs(tab) { tab=it; model.clearMessage() }
                        }
                    }
                }
            }
        }
    }
}
