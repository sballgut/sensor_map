package kr.ac.campusroute.ui

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.location.*
import kr.ac.campusroute.routing.*
import kr.ac.campusroute.sharing.*
import kotlin.math.*

data class CampusState(
    val destination: String? = null,
    val route: Route? = null,
    val navigating: Boolean = false,
    val mapPreview: Boolean = false,
    val travelled: Double = 0.0,
    val location: MapLocationState = MapLocationState(LocationCondition.PERMISSION_REQUIRED),
    val offRoute: Boolean = false,
    val arrived: Boolean = false,
    val planning: Boolean = false,
    val departureDialog: Boolean = false,
    val indoorBuildingId: String? = null,
    /** Set while waiting to come within reach of a walkway; planning is retried automatically. */
    val offWalkway: DepartureResult.OffWalkway? = null,
    val message: String? = null
)
class CampusViewModel(
    val campus: Campus,
    private val planner: RoutePlanner = AStar(),
    private val nowElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val planningDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    private val mutable = MutableStateFlow(CampusState())
    val state = mutable.asStateFlow()
    private var planning: Job?=null
    private var indoorSelectedAt: Long = Long.MIN_VALUE
    private var tracker: GuidanceTracker?=null
    private var lastFix: MapFix?=null
    /** Why the last automatic recalculation failed; shown while still off route. */
    private var replanProblem: String?=null
    private val locationGate=LiveLocationGate(campus.originLatitude,campus.originLongitude)
    fun select(id: String?) {
        if(id!=null && campus.destinations.none { it.id==id }) return
        if(state.value.navigating || state.value.destination==id) return
        planning?.cancel()
        mutable.update { it.copy(destination=id,route=null,message=null,planning=false,arrived=false,indoorBuildingId=null,offWalkway=null,departureDialog=false) }
    }
    fun updateLocation(input: MapLocationState) {
        val location=locationGate.update(input)
        mutable.update { it.copy(location=location) }
        val fix=location.fix ?: return
        val current=state.value
        if(lastFix?.elapsedRealtimeMs==fix.elapsedRealtimeMs) return
        val point=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(!current.navigating) { retryDeparture(location,fix,point); return }
        val route=current.route ?: return
        val tracker=tracker ?: return
        val accuracy=fix.accuracyMetres
        if(current.arrived || !location.canFollow || accuracy==null || !isValidFix(fix.source,nowElapsedMs()-fix.elapsedRealtimeMs,accuracy)) return
        lastFix=fix
        val building=locateBuilding(campus,point,accuracy)
        if(building.relation==BuildingRelation.INSIDE_FOOTPRINT && boundaryDistance(point,building.building!!.footprint)>accuracy) {
            tracker.resetArrivalCount()
            mutable.update { it.copy(message="건물 내부로 추정되어 실외 경로 진행을 잠시 멈춥니다.") }
            return
        }
        val guidance=tracker.update(GuidanceFix(point,accuracy,fix.elapsedRealtimeMs,valid=true))
        if(!guidance.offRoute) replanProblem=null
        // After a recalculation failed for being off the walkway, watch for coming back within reach.
        val waiting=current.offWalkway!=null && guidance.offRoute
        val still=if(waiting) offWalkway(point) else null
        if(still!=null) replanProblem=offWalkwayMessage(still)
        mutable.update { it.copy(travelled=guidance.travelledMetres,offRoute=guidance.offRoute,arrived=guidance.arrived,offWalkway=still,
            message=when {
                guidance.arrived -> "목적지 인근 보행로에 도착했습니다."
                !guidance.offRoute -> null
                route.origin==RouteOrigin.SHARED -> "경로에서 벗어났습니다. 현재 위치에서 다시 찾기를 눌러 주세요."
                else -> replanProblem ?: "경로에서 벗어났습니다. 새 경로를 찾습니다."
            }) }
        if(guidance.recalculate || waiting && still==null) replan(route,point)
    }
    private fun policyFor(route: Route)=if(route.origin==RouteOrigin.SHARED) OffRoutePolicy.SHOW_ONLY else OffRoutePolicy.RECALCULATE
    private fun follow(route: Route) {
        tracker=GuidanceTracker(route.nodes.map { it.position },policyFor(route))
        replanProblem=null
    }
    private fun offWalkway(point: Point): DepartureResult.OffWalkway? = nearestWalkway(campus,point)
        ?.takeIf { it.distanceMetres>GuidanceCriteria.MAX_START_DISTANCE_METRES }
        ?.let { DepartureResult.OffWalkway(it.point,it.distanceMetres,bearing(point,it.point)) }
    private fun offWalkwayMessage(result: DepartureResult.OffWalkway): String {
        val names=listOf("북","북동","동","남동","남","남서","서","북서")
        val direction=names[Math.floorMod((result.bearingRadians/(PI/4)).roundToInt(),8)]
        return "보행로에서 벗어나 있습니다. ${direction}쪽 약 ${ceil(result.distanceMetres).toInt()}m에 보행로가 있습니다."
    }
    private fun problemMessage(result: DepartureResult): String? = when(result) {
        is DepartureResult.Found -> null
        is DepartureResult.OffWalkway -> offWalkwayMessage(result)
        DepartureResult.NoConnectedPath -> "목적지까지 이어진 보행로가 없습니다."
        is DepartureResult.InsideBuilding -> "${result.building.name.ifBlank { "건물" }} 안으로 추정됩니다. 출구 밖에서 다시 시도해 주세요."
    }
    /** A departure refused for being off the walkway starts again once the walkway is within reach. */
    private fun retryDeparture(location: MapLocationState, fix: MapFix, point: Point) {
        val current=state.value
        if(current.offWalkway==null || current.planning || current.departureDialog || !location.canFollow ||
            (fix.accuracyMetres ?: Double.MAX_VALUE)>GuidanceCriteria.VALID_FIX_MAX_ACCURACY_METRES) return
        lastFix=fix
        val still=offWalkway(point)
        if(still==null) start()
        else mutable.update { it.copy(offWalkway=still,message=offWalkwayMessage(still)) }
    }
    /** Keeps the old route when no new one can be calculated. */
    private fun replan(route: Route, position: Point) {
        val target=campus.destinations.firstOrNull { it.id==state.value.destination } ?: return
        if(state.value.planning) return
        if(!containsPoint(position,campus.boundary)) {
            replanProblem="길찾기는 충북대학교 개신캠퍼스 안에서 사용할 수 있습니다."
            mutable.update { it.copy(message=replanProblem) }
            return
        }
        planning?.cancel()
        mutable.update { it.copy(planning=true) }
        planning=viewModelScope.launch {
            val result=withContext(planningDispatcher) { planFromPosition(campus,position,target.nodeId,planner) }
            val now=state.value
            if(!now.navigating || now.arrived || !now.offRoute || now.route!==route) { mutable.update { it.copy(planning=false) }; return@launch }
            if(result is DepartureResult.Found) {
                follow(result.route)
                mutable.update { it.copy(route=result.route,travelled=0.0,offRoute=false,planning=false,offWalkway=null,message=null) }
            } else {
                replanProblem=problemMessage(result)
                mutable.update { it.copy(planning=false,offWalkway=result as? DepartureResult.OffWalkway,message=replanProblem) }
            }
        }
    }
    fun requestStart() {
        if(state.value.destination!=null) mutable.update { it.copy(departureDialog=true,offWalkway=null,message=null) }
    }
    fun dismissDeparture() { mutable.update { it.copy(departureDialog=false) } }
    fun selectIndoorBuilding(id: String) {
        if(campus.buildings.none { it.id==id && it.footprint.size>=3 }) return
        planning?.cancel()
        indoorSelectedAt=state.value.location.fix?.elapsedRealtimeMs ?: Long.MIN_VALUE
        mutable.update { it.copy(indoorBuildingId=id,offWalkway=null,departureDialog=false,route=null,planning=false,navigating=false,message=null) }
    }
    fun cancelIndoorDeparture() { mutable.update { it.copy(indoorBuildingId=null,message=null) } }
    fun start() {
        dismissDeparture()
        val snapshot=state.value
        val target=campus.destinations.firstOrNull { it.id==snapshot.destination } ?: return
        val fix=snapshot.location.fix
        fun error(message: String) { mutable.update { it.copy(message=message) } }
        if(!snapshot.location.canFollow || fix==null || (fix.accuracyMetres ?: Double.MAX_VALUE)>GuidanceCriteria.VALID_FIX_MAX_ACCURACY_METRES) {
            error("정확한 현재 위치가 필요합니다. 위치 권한을 허용하고 실외에서 수신을 기다려 주세요."); return
        }
        val position=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(!containsPoint(position,campus.boundary)) { error("길찾기는 충북대학교 개신캠퍼스 안에서 사용할 수 있습니다."); return }
        val buildingLocation=locateBuilding(campus,position,fix.accuracyMetres!!)
        val indoor=campus.buildings.firstOrNull { it.id==snapshot.indoorBuildingId }
        if(indoor!=null && (fix.elapsedRealtimeMs<=indoorSelectedAt || !canLeaveBuilding(indoor,position,fix.accuracyMetres))) {
            error("출구 밖에서 새 위치를 기다려 주세요. 건물 외곽과 위치 오차가 겹치면 실외 확인을 보류합니다."); return
        }
        if(buildingLocation.relation==BuildingRelation.INSIDE_FOOTPRINT) {
            error("${buildingLocation.building?.name?.ifBlank { "건물" }} 부근입니다. 출구 밖에서 위치를 다시 확인한 뒤 기본 길찾기를 시작해 주세요.")
            return
        }
        planning?.cancel()
        mutable.update { it.copy(planning=true,message=null) }
        planning=viewModelScope.launch {
            val result=withContext(planningDispatcher) { planFromPosition(campus,position,target.nodeId,planner) }
            if(result !is DepartureResult.Found) {
                val problem=problemMessage(result)
                val following=state.value.route?.takeIf { state.value.navigating }
                if(following!=null) replanProblem=problem
                // A shared route is never replaced automatically, so it does not wait for a walkway.
                val waiting=(result as? DepartureResult.OffWalkway)?.takeIf { following?.origin!=RouteOrigin.SHARED }
                mutable.update { it.copy(planning=false,offWalkway=waiting,message=problem) }
                return@launch
            }
            follow(result.route); lastFix=null
            mutable.update { it.copy(route=result.route,navigating=true,mapPreview=false,travelled=0.0,offRoute=false,arrived=false,planning=false,message=null,indoorBuildingId=null,offWalkway=null) }
            updateLocation(state.value.location)
        }
    }
    /** Leaving the map also stops waiting for a walkway, so guidance cannot start unexpectedly. */
    fun clearMessage() { mutable.update { it.copy(message=null,offWalkway=null) } }
    fun startShared(shared: SharedRoute) {
        val snapshot=state.value
        val fix=snapshot.location.fix
        if(!snapshot.location.canFollow || fix==null || (fix.accuracyMetres ?: Double.MAX_VALUE)>GuidanceCriteria.VALID_FIX_MAX_ACCURACY_METRES) {
            mutable.update { it.copy(message="정확한 현재 위치를 수신한 뒤 시작해 주세요.") }; return
        }
        val route=runCatching { shared.resolve(campus) }.getOrElse { problem ->
            mutable.update { it.copy(message=problem.message) }; return
        }
        val position=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(locateBuilding(campus,position,fix.accuracyMetres!!).relation==BuildingRelation.INSIDE_FOOTPRINT) {
            mutable.update { it.copy(message="건물 출구 밖에서 위치가 확인된 후 공유 경로를 시작해 주세요.") }; return
        }
        if(!containsPoint(position,campus.boundary) || position.distance(route.nodes.first().position)>30) {
            mutable.update { it.copy(message="공유 경로의 시작점 30m 이내로 이동한 뒤 시작해 주세요.") }; return
        }
        planning?.cancel(); follow(route); lastFix=null
        mutable.update { it.copy(destination=shared.destinationId,route=route,navigating=true,mapPreview=false,travelled=0.0,offRoute=false,arrived=false,planning=false,message=null,indoorBuildingId=null,offWalkway=null) }
        updateLocation(state.value.location)
    }
    fun end() { planning?.cancel(); tracker=null; replanProblem=null; mutable.update { it.copy(navigating=false,mapPreview=false,planning=false,offWalkway=null) } }
    fun toggleMap() { mutable.update { it.copy(mapPreview=!it.mapPreview) } }
}
