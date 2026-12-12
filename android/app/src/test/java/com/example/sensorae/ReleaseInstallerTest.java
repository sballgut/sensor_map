package com.example.sensorae;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import org.junit.Test;
import static org.junit.Assert.*;

public class ReleaseInstallerTest {
    @Test public void overlappingGuidanceOwnersBlockInstallAndRollbackUntilBothEnd() {
        ReleaseInstaller installer = new ReleaseInstaller(new java.io.File("unused"), null);
        Object navigation = new Object(), collection = new Object();
        installer.setGuidanceActive(navigation, true);
        installer.setGuidanceActive(navigation, true);
        installer.setGuidanceActive(collection, true);
        installer.setGuidanceActive(collection, false);
        assertTrue(assertThrows(IOException.class, () -> installer.install("bad")).getMessage().contains("안내 중"));
        assertTrue(assertThrows(IOException.class, installer::rollback).getMessage().contains("안내 중"));
        installer.setGuidanceActive(navigation, false);
        assertEquals("Invalid server address", assertThrows(IOException.class, () -> installer.install("bad")).getMessage());
        assertEquals("No previous release available", assertThrows(IOException.class, installer::rollback).getMessage());
    }

    private JsonObject manifest() {
        JsonObject result = new JsonObject(); result.addProperty("version", "v1"); result.addProperty("compatibility", 1);
        JsonArray assets = new JsonArray();
        for (String name : new String[]{"map", "graph", "destinations", "model"}) {
            JsonObject asset = new JsonObject(); asset.addProperty("name", name);
            asset.addProperty("url", "/v1/assets/v1/" + name + ".json"); asset.addProperty("size", 10);
            asset.addProperty("sha256", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"); assets.add(asset);
        }
        result.add("assets", assets); return result;
    }
    @Test public void validatesCompleteRelease() throws Exception { ReleaseInstaller.validateManifest(manifest()); }
    @Test public void rejectsPathTraversalAndUnsafeVersions() {
        for (String name : new String[]{"../v1", "v1/graph", "v1..old", "v1.", "", "/x"}) assertFalse(name, ReleaseInstaller.safeVersion(name));
        assertTrue(ReleaseInstaller.safeVersion("2026-11-16_v1.0"));
    }
    @Test(expected=IOException.class) public void rejectsIncompatibleRelease() throws Exception {
        JsonObject manifest = manifest(); manifest.addProperty("compatibility", 2); ReleaseInstaller.validateManifest(manifest);
    }
    @Test(expected=IOException.class) public void rejectsMissingAsset() throws Exception {
        JsonObject manifest = manifest(); manifest.getAsJsonArray("assets").remove(0); ReleaseInstaller.validateManifest(manifest);
    }
    @Test(expected=IOException.class) public void rejectsOversizedAsset() throws Exception {
        JsonObject manifest = manifest(); manifest.getAsJsonArray("assets").get(0).getAsJsonObject().addProperty("size", ReleaseInstaller.MAX_ASSET_BYTES + 1);
        ReleaseInstaller.validateManifest(manifest);
    }
    @Test(expected=IOException.class) public void rejectsForeignOrigin() throws Exception {
        ReleaseInstaller.resolveAsset(new URI("https://example.test/"), "https://other.test/map");
    }
    @Test public void resolvesRelativeAssets() throws Exception {
        assertEquals("https://example.test/v1/assets/v1/map.json", ReleaseInstaller.resolveAsset(new URI("https://example.test/"), "/v1/assets/v1/map.json").toString());
    }
    @Test(expected=IOException.class) public void rejectsHashNotSha256() throws Exception {
        JsonObject manifest = manifest(); manifest.getAsJsonArray("assets").get(0).getAsJsonObject().addProperty("sha256", "not-a-hash");
        ReleaseInstaller.validateManifest(manifest);
    }
    /** One-request stand-in for the team server: records the request line and headers, answers with [body]. */
    private static java.net.ServerSocket answerOnce(String body, java.util.List<String> request) throws IOException {
        java.net.ServerSocket server = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
        new Thread(() -> {
            try (java.net.Socket socket = server.accept()) {
                java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(socket.getInputStream(), java.nio.charset.StandardCharsets.US_ASCII));
                for (String line = reader.readLine(); line != null && !line.isEmpty(); line = reader.readLine()) request.add(line);
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: " + bytes.length + "\r\n\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                socket.getOutputStream().write(bytes);
                socket.getOutputStream().flush();
            } catch (IOException ignored) { }
        }).start();
        return server;
    }
    @Test public void availableVersionReadsOnlyTheManifestAndChangesNothing() throws Exception {
        java.io.File root = new java.io.File("build/tmp/release-check-" + java.util.UUID.randomUUID());
        ReleaseInstaller installer = new ReleaseInstaller(root, null);
        java.util.List<String> request = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        try (java.net.ServerSocket server = answerOnce(manifest().toString(), request)) {
            assertEquals("v1", installer.availableVersion("http://127.0.0.1:" + server.getLocalPort(), 2000));
        }
        assertEquals("GET /v1/releases/current HTTP/1.1", request.get(0));
        for (String line : request) assertFalse("no token is sent", line.toLowerCase(java.util.Locale.ROOT).startsWith("authorization"));
        assertFalse("nothing is written while only checking", root.exists());
        assertNull(installer.currentVersion());
    }
    @Test public void availableVersionFailsWhenTheServerIsUnreachableOrTheManifestIsInvalid() throws Exception {
        ReleaseInstaller installer = new ReleaseInstaller(new java.io.File("unused"), null);
        int closed;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) { closed = socket.getLocalPort(); }
        assertThrows(IOException.class, () -> installer.availableVersion("http://127.0.0.1:" + closed, 1000));
        assertEquals("Invalid server address", assertThrows(IOException.class, () -> installer.availableVersion("bad", 1000)).getMessage());
        JsonObject broken = manifest(); broken.getAsJsonArray("assets").remove(0);
        try (java.net.ServerSocket server = answerOnce(broken.toString(), new java.util.ArrayList<>())) {
            assertThrows(IOException.class, () -> installer.availableVersion("http://127.0.0.1:" + server.getLocalPort(), 2000));
        }
    }
    @Test public void guidanceActiveFollowsTheOwners() {
        ReleaseInstaller installer = new ReleaseInstaller(new java.io.File("unused"), null);
        Object navigation = new Object(), collection = new Object();
        assertFalse(installer.guidanceActive());
        installer.setGuidanceActive(navigation, true); installer.setGuidanceActive(collection, true);
        installer.setGuidanceActive(navigation, false);
        assertTrue(installer.guidanceActive());
        installer.setGuidanceActive(collection, false);
        assertFalse(installer.guidanceActive());
    }
}
