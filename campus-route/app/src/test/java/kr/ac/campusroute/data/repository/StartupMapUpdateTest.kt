package kr.ac.campusroute.data.repository

import kr.ac.campusroute.data.repository.StartupMapUpdate.Outcome
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executor

/** RF-26 with RF-28 and RF-29: the once-per-start check for a newer map bundle. */
class StartupMapUpdateTest {
    private class Phone(var server: String?="http://team.test:8080", var permitted: Boolean=true, var current: String?="v1",
                        var latest: () -> String={ "v2" }, var guidance: Boolean=false) {
        val checked=mutableListOf<String>()
        val installs=mutableListOf<String>()
        var install: (String) -> String={ base -> current=latest(); current!! }
        val queued=mutableListOf<Runnable>()
        fun update(executor: Executor=Executor { it.run() })=StartupMapUpdate({ server },{ permitted },{ current },
            { checked.add(it);latest() },{ installs.add(it);install(it) },{ guidance },executor)
    }

    @Test fun withoutAStoredServerNothingIsChecked() {
        val phone=Phone(server=null);val update=phone.update()
        update.trigger()
        assertEquals(Outcome.NOT_CONFIGURED,update.last)
        assertTrue(phone.checked.isEmpty() && phone.installs.isEmpty())
        assertNull(update.installed.value)
    }
    @Test fun aServerCountsOnlyWithAnAddressAndATokenStoredForIt() {
        val none: (String) -> Boolean={ false }
        assertNull(configuredTeamServer(null,none,null,null))
        assertNull("address without a token",configuredTeamServer("http://a.test:8080",none,"http://b.test:8080",""))
        assertNull("token without an address",configuredTeamServer("  ",{ true },"","token"))
        assertEquals("http://a.test:8080",configuredTeamServer(" http://a.test:8080 ",{ it=="http://a.test:8080" },"http://b.test:8080","token"))
        assertEquals("the collection screen's server when the shared-route screen has no token",
            "http://b.test:8080",configuredTeamServer("http://a.test:8080",none,"http://b.test:8080","token"))
    }
    @Test fun withoutTheLocalNetworkPermissionNothingIsRequested() {
        val phone=Phone(permitted=false);val update=phone.update()
        update.trigger()
        assertEquals(Outcome.NOT_PERMITTED,update.last)
        assertTrue(phone.checked.isEmpty() && phone.installs.isEmpty())
    }
    @Test fun aNewerVersionIsInstalledOnceAndReported() {
        val phone=Phone();val update=phone.update()
        update.trigger()
        assertEquals(Outcome.INSTALLED,update.last)
        assertEquals(listOf("http://team.test:8080"),phone.installs)
        assertEquals("v2",update.installed.value)
        update.trigger();update.trigger()
        assertEquals("one check per app start",1,phone.checked.size)
        assertEquals(1,phone.installs.size)
    }
    @Test fun theSameVersionIsNotDownloadedAgain() {
        val phone=Phone(current="v2");val update=phone.update()
        update.trigger()
        assertEquals(Outcome.UP_TO_DATE,update.last)
        assertEquals(1,phone.checked.size)
        assertTrue(phone.installs.isEmpty())
        assertNull(update.installed.value)
    }
    @Test fun anUnreachableServerLeavesTheAppAsItWas() {
        val phone=Phone(latest={ throw IOException("connect timed out") });val update=phone.update()
        update.trigger()
        assertEquals(Outcome.UNREACHABLE,update.last)
        assertTrue(phone.installs.isEmpty())
        assertEquals("v1",phone.current)
        assertNull(update.installed.value)
        update.trigger()
        assertEquals("not retried within the same start",1,phone.checked.size)
    }
    @Test fun aFailedDownloadKeepsTheOldVersionAndIsNotRepeated() {
        val phone=Phone();phone.install={ throw IOException("Asset size/hash verification failed") }
        val update=phone.update()
        update.trigger()
        assertEquals(Outcome.FAILED,update.last)
        assertEquals("v1",phone.current)
        assertNull(update.installed.value)
        update.trigger()
        assertEquals(1,phone.installs.size)
    }
    @Test fun duringGuidanceNothingIsInstalledAndItIsAppliedOnceGuidanceEnds() {
        val phone=Phone(guidance=true);val update=phone.update()
        update.trigger()
        assertEquals(Outcome.WAITING_FOR_GUIDANCE,update.last)
        assertTrue(phone.checked.isEmpty() && phone.installs.isEmpty())
        assertEquals("v1",phone.current)
        phone.guidance=false
        update.trigger()
        assertEquals(Outcome.INSTALLED,update.last)
        assertEquals("v2",update.installed.value)
    }
    @Test fun guidanceThatStartsDuringTheDownloadPostponesTheInstallUntilItEnds() {
        val phone=Phone();val update=phone.update()
        // The installer refuses to activate once guidance holds the release, however far the download got.
        phone.install={ phone.guidance=true;throw IOException("안내 중에는 버전을 교체할 수 없습니다.") }
        update.trigger()
        assertEquals(Outcome.WAITING_FOR_GUIDANCE,update.last)
        assertEquals("v1",phone.current)
        assertNull(update.installed.value)
        phone.install={ phone.current="v2";"v2" }
        update.trigger()
        assertEquals("still guiding: nothing more is tried",1,phone.installs.size)
        phone.guidance=false
        update.trigger()
        assertEquals(Outcome.INSTALLED,update.last)
        assertEquals("v2",update.installed.value)
    }
    @Test fun guidanceThatEndedWhileTheInstallWasRefusedIsRetriedWithoutAnotherCall() {
        val phone=Phone()
        // Guidance is active for the first look and has ended by the time the refusal is seen.
        val seen=mutableListOf<Boolean>()
        val update=StartupMapUpdate({ phone.server },{ true },{ phone.current },{ "v2" },
            { phone.installs.add(it);phone.current="v2";"v2" },
            { seen.isEmpty().also(seen::add) },Executor { it.run() })
        update.trigger()
        assertEquals(Outcome.INSTALLED,update.last)
        assertEquals(listOf(true,false,false,false),seen)
        assertEquals(1,phone.installs.size)
        assertEquals("v2",update.installed.value)
    }
    @Test fun theCheckRunsOffTheCallingThread() {
        val phone=Phone();val update=phone.update(Executor { phone.queued.add(it) })
        update.trigger();update.trigger()
        assertEquals("handed to the background executor once",1,phone.queued.size)
        assertTrue("nothing is fetched on the caller",phone.checked.isEmpty())
        assertNull(update.last)
        phone.queued.single().run()
        assertEquals(Outcome.INSTALLED,update.last)
    }
}
