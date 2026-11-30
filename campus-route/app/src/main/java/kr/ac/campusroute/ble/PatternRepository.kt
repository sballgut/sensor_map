package kr.ac.campusroute.ble

import android.content.res.AssetManager
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.location.containsPoint
import kr.ac.campusroute.location.projectWgs84
import org.json.JSONObject

/** Derived RSSI/GPS references only; source sessions and device identifiers are not shipped. */
fun loadRoutePatterns(assets: AssetManager, campus: Campus): List<SignalPattern> {
    val root = JSONObject(assets.open("ble_route_patterns.json").bufferedReader().use { it.readText() })
    require(root.getInt("schema") == 1 && root.getString("mapVersion") == campus.version)
    val order = root.getJSONArray("sensor_order")
    require(order.length() == 34 && (0 until 34).all { order.getString(it) == "sensor %02d".format(java.util.Locale.US, it + 1) })
    val data = root.getJSONArray("fingerprints")
    require(data.length() in 1..10000)
    return (0 until data.length()).map { index ->
        val row = data.getJSONObject(index)
        val point = projectWgs84(row.getDouble("lat"), row.getDouble("lon"), campus.originLatitude, campus.originLongitude)
        require(containsPoint(point, campus.boundary))
        val signal = row.getJSONArray("rssi")
        require(signal.length() == order.length())
        val values = (0 until signal.length()).mapNotNull { i ->
            val value = signal.getDouble(i)
            require(value.isFinite() && value in -105.0..0.0)
            if (value == -105.0) null else order.getString(i) to value
        }.toMap()
        SignalPattern(point, values)
    }
}
