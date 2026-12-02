package kr.ac.campusroute.sharing

import android.content.Context
import kr.ac.campusroute.domain.model.Campus

/**
 * Shared routes kept on the phone. Only explicitly received route definitions are stored, never the user's
 * measured positions. Format, checks and states are in [SharedRouteArchive]; this class only supplies the storage.
 */
class SharedRouteStore(context: Context, private val campus: Campus) {
    private val preferences=context.applicationContext.getSharedPreferences("received_routes",Context.MODE_PRIVATE)
    private val archive=SharedRouteArchive(object: SharedRouteStorage {
        override fun readRoutes(): String? = preferences.getString("routes",null)
        override fun writeRoutes(text: String) { check(preferences.edit().putString("routes",text).commit()) { "경로를 저장하지 못했습니다." } }
        override fun readWithdrawn(): Set<String> = preferences.getStringSet("withdrawn",emptySet())!!.toSet()
        override fun writeWithdrawn(ids: Set<String>) { check(preferences.edit().putStringSet("withdrawn",ids).commit()) { "철회 상태를 저장하지 못했습니다." } }
    })
    /** Every stored route with its state on this map. A route that cannot be used stays in the list. */
    fun entries(): List<StoredRoute> = archive.entries(campus)
    fun import(text: String): SharedRoute = archive.import(text,campus)
    fun save(route: SharedRoute) = archive.save(route,campus)
    fun withdrawn(): Set<String> = archive.withdrawn()
    fun markWithdrawn(ids: Set<String>) = archive.markWithdrawn(ids)
    /** [key] is [StoredRoute.key]. */
    fun delete(key: String) = archive.delete(key)
    /**
     * Call after the phone's map has been replaced with [newCampus]: judges every stored route against it.
     * Graph routes whose nodes are gone or no longer joined come back as MAP_CHANGED; nothing is deleted or rewritten.
     */
    fun recheck(newCampus: Campus): List<StoredRoute> = archive.entries(newCampus)
}
