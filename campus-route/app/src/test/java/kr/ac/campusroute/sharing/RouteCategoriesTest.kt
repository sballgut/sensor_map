package kr.ac.campusroute.sharing

import org.junit.Assert.*
import org.junit.Test

class RouteCategoriesTest {
    @Test fun deletingCategoryKeepsOtherAssignmentsAndUnassignsOnlyItsRoutes() {
        var data=RouteCategories().add("등교").add("산책")
        val a=data.categories[0].id;val b=data.categories[1].id
        data=data.assign("route1",a).assign("route2",b).delete(a)
        assertNull(data.assignments["route1"])
        assertEquals(b,data.assignments["route2"])
        assertEquals(listOf("산책"),data.categories.map {it.name})
    }
    @Test fun renameAndMovePreserveStableIds() {
        var data=RouteCategories().add(" 등교 ").add("산책")
        val a=data.categories[0].id;val b=data.categories[1].id
        data=data.assign("route1",a).rename(a,"수업 가는 길")
        assertEquals(a,data.assignments["route1"])
        data=data.assign("route1",b)
        assertEquals(b,data.assignments["route1"])
        assertNull(data.assign("route1",null).assignments["route1"])
    }
    @Test fun rejectsBlankDuplicateAndUnknownCategory() {
        val data=RouteCategories().add("등교")
        assertThrows(IllegalArgumentException::class.java) {data.add(" ")}
        assertThrows(IllegalArgumentException::class.java) {data.add(" 등교 ")}
        assertThrows(IllegalArgumentException::class.java) {data.assign("route","missing")}
    }
}
