package kr.ac.campusroute.ble

import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.routing.matchRoute
import kotlin.math.*

data class SignalPattern(val point: Point, val signals: Map<String, Double>)
enum class PatternVerdict { UNKNOWN, CHECKING, MATCH, DIFFERENT }
data class PatternResult(val verdict: PatternVerdict, val message: String)

/** Pure BLE evidence, never a navigation position or a definitive off-route decision. */
class RoutePatternChecker(private val route: Route, private val patterns: List<SignalPattern>) {
    private var previous: PatternVerdict? = null
    private var streak = 0
    private var previousAlong: Double? = null
    fun reset() { previous = null; streak = 0; previousAlong = null }
    private fun unknown(message: String): PatternResult {
        reset()
        return PatternResult(PatternVerdict.UNKNOWN, message)
    }
    fun evaluate(signals: Map<String, Double>, expectedAlong: Double?): PatternResult {
        if (expectedAlong == null || !expectedAlong.isFinite()) return unknown("현재 구간 위치 확인 대기")
        val mapped = patterns.map { it to matchRoute(route, it.point) }
        fun near(offset: Double, along: Double) = offset <= 20 && abs(along - expectedAlong) <= 50
        if (mapped.none { (p, m) -> p.signals.size >= 2 && near(m.offset, m.along) })
            return unknown("이 구간의 BLE 비교 자료 없음")
        if (signals.size < 2) return unknown("반복 수신 센서 부족 · 확인 불가")
        val scored = mapped.mapNotNull { (p, m) ->
            if (p.signals.keys.intersect(signals.keys).size < 2) return@mapNotNull null
            val keys = p.signals.keys + signals.keys
            val distance = sqrt(keys.sumOf { ((p.signals[it] ?: -105.0) - (signals[it] ?: -105.0)).pow(2) } / keys.size)
            Triple(p, m, distance)
        }.sortedBy { it.third }
        val best = scored.firstOrNull() ?: return unknown("일치하는 수집 패턴 없음")
        if (best.third > 12) return unknown("신호 패턴이 불명확함")
        if (scored.drop(1).any { it.third - best.third < 3 &&
                (it.first.point.distance(best.first.point) > 40 ||
                    near(it.second.offset, it.second.along) != near(best.second.offset, best.second.along)) })
            return unknown("여러 구간의 신호가 비슷함 · 확인 불가")
        val verdict = if (near(best.second.offset, best.second.along)) PatternVerdict.MATCH else PatternVerdict.DIFFERENT
        if (verdict == PatternVerdict.MATCH) {
            val delta = previousAlong?.let { best.second.along - it }
            if (delta != null && (delta < -20 || delta > 60)) return unknown("수신 구간 순서 확인 필요")
            previousAlong = best.second.along
        } else previousAlong = null
        streak = if (previous == verdict) streak + 1 else 1
        previous = verdict
        if (streak < 3) return PatternResult(PatternVerdict.CHECKING, "경로 신호 확인 중 $streak/3")
        return if (verdict == PatternVerdict.MATCH) PatternResult(verdict, "예상 경로 구간과 BLE 패턴 일치")
            else PatternResult(verdict, "예상 구간과 다른 신호 · 경로 확인 필요")
    }
}

/** Non-overlapping 10 s windows. A sensor needs 3 distinct packets spanning at least 2 s. */
class SignalWindow {
    private data class Sample(val at: Long, val rssi: Int)
    private val samples = mutableMapOf<String, MutableList<Sample>>()
    private var lastFinished = Long.MIN_VALUE
    fun add(id: String, rssi: Int, timestamp: Long, now: Long) {
        if (timestamp <= lastFinished || rssi !in -104..0 || timestamp > now || now - timestamp > 3000) return
        val values = samples.getOrPut(id) { mutableListOf() }
        if (values.lastOrNull()?.at?.let { timestamp <= it } == true) return
        values.add(Sample(timestamp, rssi))
        if (values.size > 200) values.removeAt(0)
    }
    fun finish(now: Long): Map<String, Double> {
        val result = samples.mapNotNull { (id, list) ->
            val fresh = list.filter { now - it.at in 0..10000 }
            if (fresh.size < 3 || fresh.last().at - fresh.first().at < 2000 || now - fresh.last().at > 3000) null
            else {
                val sorted = fresh.map { it.rssi }.sorted()
                val n = sorted.size
                id to if (n % 2 == 0) (sorted[n/2-1] + sorted[n/2]) / 2.0 else sorted[n/2].toDouble()
            }
        }.toMap()
        samples.clear()
        lastFinished = now
        return result
    }
    fun clear() = samples.clear()
}
