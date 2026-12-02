package kr.ac.campusroute.sharing

import java.util.UUID

data class RouteCategory(val id: String,val name: String)
data class RouteCategories(val categories: List<RouteCategory> = emptyList(),val assignments: Map<String,String> = emptyMap()) {
    fun add(name: String): RouteCategories {
        val clean=checkedName(name,null)
        require(categories.size<30) { "카테고리는 최대 30개까지 만들 수 있어요." }
        return copy(categories=categories+RouteCategory(UUID.randomUUID().toString(),clean))
    }
    fun rename(id: String,name: String): RouteCategories {
        require(categories.any { it.id==id })
        val clean=checkedName(name,id)
        return copy(categories=categories.map { if(it.id==id) it.copy(name=clean) else it })
    }
    fun delete(id: String)=copy(categories=categories.filterNot { it.id==id },assignments=assignments.filterValues { it!=id })
    fun assign(routeKey: String,category: String?): RouteCategories {
        require(category==null || categories.any { it.id==category })
        return copy(assignments=if(category==null) assignments-routeKey else assignments+(routeKey to category))
    }
    private fun checkedName(name: String,except: String?): String {
        val clean=name.trim()
        require(clean.isNotEmpty() && clean.length<=24) { "이름은 1~24자로 입력해 주세요." }
        require(categories.none { it.id!=except && it.name.equals(clean,true) }) { "같은 이름의 카테고리가 있어요." }
        return clean
    }
}
