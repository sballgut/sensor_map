package com.example.sensorae;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.ServerSocket;
import java.net.Socket;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.FutureTask;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;
import static org.junit.Assert.*;

public class BatchFailureTest {
    private static final class Queue implements BatchUploader.Queue {
        final Set<String> pending = new HashSet<>(Set.of("ok", "bad", "missing"));
        final Set<String> failed = new HashSet<>();
        public void markAttempt(Set<String> ids) {}
        public int countPending() { return pending.size(); }
        public void applyResults(BatchUploader.Outcomes outcomes) {
            failed.addAll(outcomes.failed);
            pending.removeAll(outcomes.failed);
            pending.removeAll(outcomes.accepted);
        }
    }

    @Test public void bothQueuesRetryOutagesAndOnlyRejectExplicitErrors() throws Exception {
        for (BatchUploader.Endpoint endpoint : BatchUploader.Endpoint.values()) {
            ServerSocket server = new ServerSocket();
            server.bind(new InetSocketAddress("127.0.0.1", 0));
            server.setSoTimeout(8000);
            FutureTask<Void> replies = new FutureTask<>(() -> {
                for (int attempt = 0; attempt < 2; attempt++) {
                    try (Socket socket = server.accept()) {
                    socket.setSoTimeout(8000);
                    BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
                    assertEquals("POST " + endpoint.path + " HTTP/1.1", reader.readLine());
                    int length = 0;
                    for (String header; !(header = reader.readLine()).isEmpty();) {
                        String[] pair = header.split(":", 2);
                        if (pair[0].equalsIgnoreCase("Content-Length")) length = Integer.parseInt(pair[1].trim());
                    }
                    char[] chars = new char[length];

                    for (int offset = 0; offset < length;) {
                        int n = reader.read(chars, offset, length - offset);
                        if (n < 0) throw new java.io.EOFException();
                        offset += n;
                    }
                    if (attempt == 0) {
                        socket.getOutputStream().write("HTTP/1.1 503 Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        continue;
                    }
                    String input = new String(chars);
                    JsonObject body = JsonParser.parseString(input).getAsJsonObject();
                    JsonArray results = new JsonArray();
                    for (String id : new String[]{"ok", "bad"}) {
                        JsonObject item = new JsonObject();
                        item.addProperty(endpoint.idField, id);
                        item.addProperty("status", id.equals("ok") ? "duplicate" : "error");
                        results.add(item);
                    }
                    JsonObject reply = new JsonObject();
                    reply.add("batch_id", body.get("batch_id"));
                    reply.add("results", results);
                    byte[] bytes = reply.toString().getBytes(StandardCharsets.UTF_8);
                    socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: " + bytes.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    socket.getOutputStream().write(bytes);
                    }
                }
                return null;
            });
            new Thread(replies).start();
            try {
                Queue queue = new Queue();
                JsonArray rows = new JsonArray();
                for (String id : queue.pending) {
                    JsonObject item = new JsonObject();
                    item.addProperty(endpoint.idField, id);
                    rows.add(item);
                }
                String base = "http://127.0.0.1:" + server.getLocalPort();
                assertEquals(3, BatchUploader.upload(base, "token", endpoint, rows, queue).pending);
                assertTrue(queue.failed.isEmpty());
                BatchUploader.Result result = BatchUploader.upload(base, "token", endpoint, rows, queue);
                assertEquals(1, result.acknowledged);
                assertEquals(1, result.rejected);
                assertEquals(Set.of("bad"), queue.failed);
                assertEquals(Set.of("missing"), queue.pending);
                replies.get();
            } finally { server.close(); }
        }
    }
}
