package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.Route
import kr.ac.campusroute.domain.model.RouteOrigin

/** C1 creates this synthetic first node only for an unmapped, straight approach. */
fun Route.hasUnmappedApproach(): Boolean = origin==RouteOrigin.LOCAL && nodes.size>1 && nodes.first().id=="__live_start__"
