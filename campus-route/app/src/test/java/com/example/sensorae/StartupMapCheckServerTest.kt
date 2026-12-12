package com.example.sensorae

import com.sun.net.httpserver.HttpServer
import kr.ac.campusroute.data.repository.StartupMapUpdate
import kr.ac.campusroute.data.repository.StartupMapUpdate.Outcome
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executor

/** RF-26 against a local stand-in for the team server, through the installer's own version check. */
class StartupMapCheckServerTest {
    private val manifest="""{"version":"team-release-002","compatibility":1,"assets":[""" +
        listOf("map","graph","destinations","model").joinToString(",") {
            """{"name":"$it","url":"/v1/assets/team-release-002/$it.json","size":10,"sha256":"${"a".repeat(64)}"}"""
        } + "]}"
    private fun update(installer: ReleaseInstaller, base: String, current: String?, installs: MutableList<String>) =
        StartupMapUpdate({ base },{ true },{ current },{ installer.availableVersion(it,2000) },
            { installs.add(it);"team-release-002" },{ installer.guidanceActive() },Executor { it.run() })

    @Test fun publishedVersionStartsTheInstallAndTheInstalledOneDoesNot() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val paths=mutableListOf<String>()
        server.createContext("/") { x ->
            paths.add(x.requestURI.path)
            val bytes=manifest.toByteArray()
            x.sendResponseHeaders(200,bytes.size.toLong());x.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val base="http://127.0.0.1:${server.address.port}"
            val installer=ReleaseInstaller(File("unused"),null)
            val installs=mutableListOf<String>()
            val newer=update(installer,base,"team-release-001",installs)
            newer.trigger()
            assertEquals(Outcome.INSTALLED,newer.last)
            assertEquals(listOf(base),installs)
            assertEquals("team-release-002",newer.installed.value)
            val same=update(installer,base,"team-release-002",installs)
            same.trigger()
            assertEquals(Outcome.UP_TO_DATE,same.last)
            assertEquals(1,installs.size)
            assertEquals(listOf("/v1/releases/current","/v1/releases/current"),paths)
        } finally { server.stop(0) }
    }
    @Test fun serverThatCannotBeReachedChangesNothing() {
        val closed=ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val installs=mutableListOf<String>()
        val update=update(ReleaseInstaller(File("unused"),null),"http://127.0.0.1:$closed","team-release-001",installs)
        update.trigger()
        assertEquals(Outcome.UNREACHABLE,update.last)
        assertTrue(installs.isEmpty())
        assertNull(update.installed.value)
    }
    @Test fun installerHeldByGuidanceIsLeftAloneUntilReleased() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/") { x ->
            val bytes=manifest.toByteArray()
            x.sendResponseHeaders(200,bytes.size.toLong());x.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val installer=ReleaseInstaller(File("unused"),null)
            val installs=mutableListOf<String>()
            val update=update(installer,"http://127.0.0.1:${server.address.port}","team-release-001",installs)
            val guidance=Any()
            installer.setGuidanceActive(guidance,true)
            update.trigger()
            assertEquals(Outcome.WAITING_FOR_GUIDANCE,update.last)
            assertTrue(installs.isEmpty())
            installer.setGuidanceActive(guidance,false)
            update.trigger()
            assertEquals(Outcome.INSTALLED,update.last)
            assertEquals(1,installs.size)
        } finally { server.stop(0) }
    }
}
