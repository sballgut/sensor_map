package kr.ac.campusroute.sharing

import android.content.Context
import com.google.gson.Gson

class RouteCategoryStore(context: Context) {
    private val prefs=context.getSharedPreferences("route_categories",Context.MODE_PRIVATE)
    fun read(): RouteCategories = prefs.getString("data",null)?.let { Gson().fromJson(it,RouteCategories::class.java) } ?: RouteCategories()
    fun write(value: RouteCategories) { check(prefs.edit().putString("data",Gson().toJson(value)).commit()) { "카테고리를 저장하지 못했습니다." } }
}
