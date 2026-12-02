package kr.ac.campusroute.location

import org.junit.Assert.*
import org.junit.Test

class PreferredLocationTest {
    private fun fix(source: String, time: Long, accuracy: Double? = 5.0, approximate: Boolean = false) =
        MapFix(36.6285,127.4565,accuracy,time,time,source=source,approximate=approximate)
    private fun PreferredLocation.pick(now: Long, gps: Boolean=true, network: Boolean=true, fine: Boolean=true) = select(now,gps,network,fine)
    @Test fun newerNetworkWinsWhenAccuracyIsEqual() {
        val p=PreferredLocation();p.accept(fix("network",10000));p.accept(fix("gps",9000))
        assertEquals("network",p.pick(11000)!!.fix!!.source)
    }
    @Test fun expiredGpsFallsBackThenRecovers() {
        val p=PreferredLocation();p.accept(fix("gps",1000));p.accept(fix("network",6000))
        assertEquals("network",p.pick(6000)!!.fix!!.source)
        assertEquals("network",p.pick(6001)!!.fix!!.source)
        p.accept(fix("gps",6500));assertEquals("gps",p.pick(6500)!!.fix!!.source)
    }
    @Test fun poorGpsAndDisabledGpsUseNetwork() {
        val p=PreferredLocation();p.accept(fix("gps",1000,60.0));p.accept(fix("network",1000,20.0))
        assertEquals("network",p.pick(1000)!!.fix!!.source)
        p.accept(fix("gps",2000));assertEquals("network",p.pick(2000,gps=false)!!.fix!!.source)
    }
    @Test fun neitherUsableFreezes() {
        val p=PreferredLocation();p.accept(fix("gps",1000));p.accept(fix("network",2000,80.0))
        assertFalse(p.pick(6500)!!.canFollow)
        assertEquals(LocationCondition.STALE,p.pick(8000)!!.condition)
    }
    @Test fun approximateMissingAccuracyAndFutureCannotFollow() {
        val p=PreferredLocation();p.accept(fix("gps",1000));p.accept(fix("network",1000))
        assertFalse(p.pick(1000,fine=false)!!.canFollow)
        p.clear();p.accept(fix("network",1000,null));assertFalse(p.pick(1000)!!.canFollow)
        p.clear();p.accept(fix("gps",5000));assertNull(p.pick(1000))
    }
    @Test fun sourceLocalOrderingAndClear() {
        val p=PreferredLocation();p.accept(fix("gps",2000));p.accept(fix("gps",1000));p.accept(fix("network",3000))
        assertEquals(2000L,p.pick(3000,network=false)!!.fix!!.elapsedRealtimeMs)
        p.clear();assertNull(p.pick(3000))
    }
    @Test fun betterAccuracyWinsAndEqualScorePrefersGps() {
        val p=PreferredLocation();p.accept(fix("gps",9000,5.0));p.accept(fix("network",10000,20.0))
        assertEquals("gps",p.pick(10000)!!.fix!!.source)
        p.accept(fix("network",11000,2.0))
        assertEquals("network",p.pick(11000)!!.fix!!.source)
        p.accept(fix("gps",11000,2.0))
        assertEquals("gps",p.pick(11000)!!.fix!!.source)
    }
    @Test fun inactiveProvidersDoNotContribute() {
        val p=PreferredLocation();p.accept(fix("gps",1000));p.accept(fix("network",1000))
        assertNull(p.pick(1000,gps=false,network=false))
    }
}
