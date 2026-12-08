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
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.roundToInt

data class CampusState(
    val destination: String? = null,
    val manualDepartureId: String? = null,
    val sharedApproach: Boolean = false,
    /** True while following a shared route that was joined part-way: only the rest of it is being guided. */
    val sharedMidEntry: Boolean = false,
    /** Set when shared guidance could not start for lack of an approach: straight distance and bearing to its start. */
    val sharedStraightLine: SharedStart.StraightLine? = null,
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
    val message: String? = null
)
class CampusViewModel(
    val campus: Campus,
    private val planner: RoutePlanner = AStar(),
    private val nowElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val planningDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** IDs of shared routes the administrator has withdrawn, read each time shared guidance is about to start. */
    private val withdrawnRouteIds: () -> Set<String> = { emptySet() },
    private val setGuidanceActive: (Any, Boolean) -> Unit = { _, _ -> }
) : ViewModel() {
    private var pendingShared: Route? = null
    private var approachNode: String? = null
    /** The map the approach was planned on; it holds the approach target when that lies part-way along a walkway. */
    private var approachCampus: Campus? = null
    private val mutable = MutableStateFlow(CampusState())
    val state = mutable.asStateFlow()
    private var planning: Job?=null
    private var tracker: GuidanceTracker?=null
    private var lastFix: MapFix?=null
    /** Why the last automatic recalculation failed; shown while still off route. */
    private var replanProblem: String?=null
    /** Shown while still on the straight approach when that approach passes through a building outline. */
    private var approachNotice: String?=null
    private var approachEndMetres=0.0
    private val locationGate=LiveLocationGate(campus.originLatitude,campus.originLongitude)
    fun select(id: String?) {
        if(id!=null && campus.destinations.none { it.id==id }) return
        if(state.value.navigating || state.value.destination==id) return
        planning?.cancel()
        mutable.update { it.copy(destination=id,manualDepartureId=null,route=null,message=null,sharedStraightLine=null,planning=false,arrived=false,indoorBuildingId=null,departureDialog=false) }
    }
    fun updateLocation(input: MapLocationState) {
        val location=locationGate.update(input)
        mutable.update { it.copy(location=location) }
        val fix=location.fix ?: return
        val current=state.value
        if(lastFix?.elapsedRealtimeMs==fix.elapsedRealtimeMs) return
        val point=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(!current.navigating) {
            if(current.departureDialog && current.manualDepartureId==null && current.route==null && !current.planning && location.canFollow &&
                isValidFix(fix.source,nowElapsedMs()-fix.elapsedRealtimeMs,fix.accuracyMetres)) start(preview=true)
            return
        }
        val route=current.route ?: return
        val tracker=tracker ?: return
        val accuracy=fix.accuracyMetres
        if(current.arrived || !location.canFollow || accuracy==null || !isValidFix(fix.source,nowElapsedMs()-fix.elapsedRealtimeMs,accuracy)) return
        lastFix=fix
        val pending=pendingShared
        if(pending!=null && point.distance(pending.nodes.first().position)<=GuidanceCriteria.SHARED_START_SWITCH_METRES) {
            pendingShared=null;approachNode=null;approachCampus=null;follow(pending)
            mutable.update { it.copy(route=pending,sharedApproach=false,travelled=0.0,arrived=false,offRoute=false,planning=false,message="공유 경로에 진입했습니다.") }
            val entry=this.tracker!!.update(GuidanceFix(point,accuracy,fix.elapsedRealtimeMs,true))
            mutable.update { it.copy(travelled=entry.travelledMetres,sharedMidEntry=isMidEntry(entry.travelledMetres)) }
            return
        }
        val guidance=tracker.update(GuidanceFix(point,accuracy,fix.elapsedRealtimeMs,valid=true))
        if(!guidance.offRoute) replanProblem=null
        mutable.update { it.copy(travelled=guidance.travelledMetres,offRoute=guidance.offRoute,arrived=guidance.arrived && pendingShared==null,
            message=when {
                guidance.arrived && pendingShared!=null -> "공유 경로 시작점까지 이동해 주세요."
                guidance.arrived -> "목적지 인근 보행로에 도착했습니다."
                !guidance.offRoute -> indoorNotice(point) ?: approachNotice?.takeIf { guidance.travelledMetres<approachEndMetres }
                route.origin==RouteOrigin.SHARED -> "경로에서 벗어났습니다. 현재 위치에서 다시 찾기를 눌러 주세요."
                else -> replanProblem ?: "경로에서 벗어났습니다. 새 경로를 찾습니다."
            }) }
        if (state.value.arrived) setGuidanceActive(this, false)
        if(guidance.recalculate) replan(route,point)
    }
    private fun indoorNotice(point: Point): String? =
        if(campus.buildings.any { footprintContains(point,it.footprint) })
            "건물 인근 보행로부터 안내합니다. 실내 통로·출입구는 지도에 없어 직접 확인해 주세요."
        else null
    private fun policyFor(route: Route)=if(route.origin==RouteOrigin.SHARED) OffRoutePolicy.SHOW_ONLY else OffRoutePolicy.RECALCULATE
    /** [found] is null for a shared route, which has no approach segment. */
    private fun follow(route: Route, found: DepartureResult.Found?=null) {
        setGuidanceActive(this, true)
        tracker=GuidanceTracker(route.nodes.map { it.position },policyFor(route))
        replanProblem=null
        // The building the route starts inside is covered by the indoor notice; only other buildings are announced here.
        val start=route.nodes.first().position
        val crossesOther=found?.approachCrossesBuilding==true && found.approachMetres>0 && route.nodes.size>1 &&
            campus.buildings.any { !footprintContains(start,it.footprint) && segmentEntersFootprint(start,route.nodes[1].position,it.footprint) }
        approachNotice=if(crossesOther) APPROACH_THROUGH_BUILDING else null
        approachEndMetres=found?.approachMetres ?: 0.0
    }
    private fun problemMessage(result: DepartureResult): String? = when(result) {
        is DepartureResult.Found -> null
        DepartureResult.NoConnectedPath -> "목적지까지 이어진 보행로가 없습니다."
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
            val result=withContext(planningDispatcher) { planFromPosition(approachCampus ?: campus,position,approachNode ?: target.nodeId,planner) }
            val now=state.value
            if(!now.navigating || now.arrived || !now.offRoute || now.route!==route) { mutable.update { it.copy(planning=false) }; return@launch }
            if(result is DepartureResult.Found) {
                follow(result.route,result)
                mutable.update { it.copy(route=result.route,travelled=0.0,offRoute=false,planning=false,message=approachNotice) }
            } else {
                replanProblem=problemMessage(result)
                mutable.update { it.copy(planning=false,message=replanProblem) }
            }
        }
    }
    fun requestStart() {
        if(state.value.destination!=null) {
            mutable.update { it.copy(departureDialog=true,manualDepartureId=null,route=null,message=null) }
            start(preview=true)
        }
    }
    fun previewFromDeparture(id: String) {
        val start=campus.destinations.firstOrNull { it.id==id } ?: return
        val target=campus.destinations.firstOrNull { it.id==state.value.destination } ?: return
        if(state.value.navigating) return
        planning?.cancel()
        mutable.update { it.copy(manualDepartureId=id,departureDialog=true,route=null,planning=true,message=null) }
        planning=viewModelScope.launch {
            val result=withContext(planningDispatcher) { planFromNode(campus,start.nodeId,target.nodeId,planner) }
            mutable.update { it.copy(route=(result as? DepartureResult.Found)?.route,planning=false,
                message=if(result is DepartureResult.Found) "선택한 출발지 기준 미리보기 · 안내는 실제 현재 위치에서 시작합니다." else problemMessage(result)) }
        }
    }
    fun dismissDeparture() { planning?.cancel(); mutable.update { it.copy(departureDialog=false,planning=false) } }
    fun selectIndoorBuilding(id: String) {
        if(campus.buildings.none { it.id==id && it.footprint.size>=3 }) return
        planning?.cancel()
        setGuidanceActive(this, false)
        mutable.update { it.copy(indoorBuildingId=id,departureDialog=false,route=null,planning=false,navigating=false,message=null) }
    }
    fun cancelIndoorDeparture() { mutable.update { it.copy(indoorBuildingId=null,message=null) } }
    fun start(preview: Boolean = false) {
        pendingShared=null;approachNode=null;approachCampus=null
        mutable.update { it.copy(sharedApproach=false,sharedMidEntry=false,sharedStraightLine=null) }
        val snapshot=state.value
        val target=campus.destinations.firstOrNull { it.id==snapshot.destination } ?: return
        val fix=snapshot.location.fix
        fun error(message: String) { mutable.update { it.copy(message=message) } }
        if(!snapshot.location.canFollow || fix==null || !isValidFix(fix.source,nowElapsedMs()-fix.elapsedRealtimeMs,fix.accuracyMetres)) {
            error("정확한 현재 위치가 필요합니다. 위치 권한을 허용하고 수신을 기다려 주세요."); return
        }
        val position=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(!containsPoint(position,campus.boundary)) { error("길찾기는 충북대학교 개신캠퍼스 안에서 사용할 수 있습니다."); return }
        planning?.cancel()
        mutable.update { it.copy(planning=true,message=null) }
        planning=viewModelScope.launch {
            val result=withContext(planningDispatcher) { planFromPosition(campus,position,target.nodeId,planner) }
            if(result !is DepartureResult.Found) {
                val problem=problemMessage(result)
                if(state.value.navigating) replanProblem=problem
                mutable.update { it.copy(planning=false,message=problem) }
                return@launch
            }
            if(preview) {
                mutable.update { it.copy(route=result.route,planning=false,message=null) }
                return@launch
            }
            follow(result.route,result); lastFix=null
            mutable.update { it.copy(manualDepartureId=null,departureDialog=false,route=result.route,navigating=true,mapPreview=false,travelled=0.0,offRoute=false,arrived=false,planning=false,message=approachNotice,indoorBuildingId=null) }
            updateLocation(state.value.location)
        }
    }
    /**
     * The current position when it is valid for guidance (a fresh, accurate fix), else null. Route lists order by
     * distance only with this; without it they show no distance.
     */
    fun validPosition(): GeoPoint? {
        val location=state.value.location
        val fix=location.fix ?: return null
        return if(location.canFollow && isValidFix(fix.source,nowElapsedMs()-fix.elapsedRealtimeMs,fix.accuracyMetres)) GeoPoint(fix.latitude,fix.longitude) else null
    }
    fun clearMessage() { mutable.update { it.copy(message=null,sharedStraightLine=null) } }
    /**
     * Starts guidance on a shared route that is on the phone. This is the one place that refuses a route the
     * administrator withdrew or that no longer fits the map, whichever screen asks. Returns the reason when
     * guidance cannot start (also shown as the message), or null when the start was accepted.
     */
    fun startShared(shared: SharedRoute): String? {
        fun refuse(reason: String): String { mutable.update { it.copy(message=reason) }; return reason }
        val stored=judgeStoredRoute(shared,campus,withdrawnRouteIds())
        val route=stored.route?.takeIf { stored.status==StoredRouteStatus.USABLE }
            ?: return refuse(stored.reason ?: "이 공유 경로는 사용할 수 없습니다.")
        val snapshot=state.value
        val fix=snapshot.location.fix
        if(!snapshot.location.canFollow || fix==null || !isValidFix(fix.source,nowElapsedMs()-fix.elapsedRealtimeMs,fix.accuracyMetres))
            return refuse("정확한 현재 위치를 수신한 뒤 시작해 주세요.")
        val position=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(!containsPoint(position,campus.boundary)) return refuse("개신캠퍼스 안에서 안내를 시작하세요.")
        planning?.cancel()
        mutable.update { it.copy(planning=true,sharedStraightLine=null) }
        planning=viewModelScope.launch {
            when(val decision=withContext(planningDispatcher) { decideSharedStart(campus,route,position,planner) }) {
                // Within reach of the line: follow the stored line as it is, from the closest point on it.
                is SharedStart.OnRoute -> {
                    pendingShared=null;approachNode=null;approachCampus=null
                    follow(route); lastFix=null
                    mutable.update { it.copy(departureDialog=false,destination=shared.destinationId,route=route,sharedApproach=false,sharedMidEntry=decision.midEntry,navigating=true,mapPreview=false,travelled=0.0,offRoute=false,arrived=false,planning=false,message=null,indoorBuildingId=null) }
                    updateLocation(state.value.location)
                }
                // Too far: a basic route to the walkway point closest to the shared start comes first. It is
                // recalculated when left; the shared line takes over within reach of its start.
                is SharedStart.Approach -> {
                    pendingShared=route;approachNode=decision.targetNodeId;approachCampus=decision.campus
                    follow(decision.departure.route,decision.departure); lastFix=null
                    mutable.update { it.copy(departureDialog=false,destination=shared.destinationId,route=decision.departure.route,sharedApproach=true,sharedMidEntry=false,navigating=true,mapPreview=false,travelled=0.0,offRoute=false,arrived=false,planning=false,message=approachNotice ?: "공유 경로 시작점까지 안내합니다.") }
                    updateLocation(state.value.location)
                }
                is SharedStart.StraightLine -> mutable.update { it.copy(planning=false,sharedStraightLine=decision,message=straightLineMessage(decision)) }
            }
        }
        return null
    }
    private fun straightLineMessage(line: SharedStart.StraightLine): String {
        val names=listOf("북","북동","동","남동","남","남서","서","북서")
        val direction=names[Math.floorMod((line.bearingRadians/(PI/4)).roundToInt(),8)]
        val metres=ceil(line.distanceMetres).toInt()
        return if(line.walkwayNearStart) "공유 시작점까지 ${direction}쪽 직선 ${metres}m · 접근 경로를 찾지 못했습니다."
            else "연결된 보행로 없음 · 공유 시작점까지 ${direction}쪽 직선 ${metres}m"
    }
    override fun onCleared() { setGuidanceActive(this, false) }
    fun end() { setGuidanceActive(this, false); pendingShared=null;approachNode=null;approachCampus=null; planning?.cancel(); tracker=null; replanProblem=null; approachNotice=null; mutable.update { it.copy(navigating=false,sharedApproach=false,sharedMidEntry=false,sharedStraightLine=null,mapPreview=false,planning=false) } }
    fun toggleMap() { mutable.update { it.copy(mapPreview=!it.mapPreview) } }
    private companion object {
        const val APPROACH_THROUGH_BUILDING="보행로까지 곧장 가는 방향에 건물이 있습니다. 주변 길로 돌아 보행로에 올라선 뒤 안내를 따라 주세요."
    }
}
