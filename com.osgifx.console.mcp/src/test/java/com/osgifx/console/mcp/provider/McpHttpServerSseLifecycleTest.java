/*******************************************************************************
 * Copyright 2021-2026 Amit Kumar Mondal
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License.  You may obtain a copy
 * of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.  See the
 * License for the specific language governing permissions and limitations under
 * the License.
 ******************************************************************************/
package com.osgifx.console.mcp.provider;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import org.eclipse.fx.core.log.Logger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class McpHttpServerSseLifecycleTest {

    private McpHttpServer server;
    private int           port;

    @BeforeEach
    public void setUp() throws Exception {
        try (var ss = new ServerSocket(0)) {
            port = ss.getLocalPort();
        }
        server                     = new McpHttpServer();
        server.sseKeepAliveSeconds = 1L;

        final var mcpProvider = new McpServerProvider();
        final var factory     = mock(LoggerFactory.class);
        when(factory.createLogger(anyString())).thenReturn(mock(Logger.class));

        setField(server, "mcpProvider", mcpProvider);
        setField(server, "factory", factory);

        final var config = mock(McpHttpServer.Configuration.class);
        when(config.port()).thenReturn(port);
        server.activate(config);
        server.start();
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    public void testTraditionalSseEndpointAndAbruptClientDisconnectCleanup() throws Exception {
        String endpointPath = null;
        try (Socket rawSocket = new Socket("127.0.0.1", port)) {
            rawSocket.setSoTimeout(5000);
            final OutputStream out = rawSocket.getOutputStream();
            out.write(("GET /sse HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nAccept: text/event-stream\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();

            final BufferedReader reader = new BufferedReader(
                    new InputStreamReader(rawSocket.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("data: /messages?sessionId=")) {
                    endpointPath = line.substring("data: ".length()).trim();
                    break;
                }
            }
            assertNotNull(endpointPath, "Expected traditional SSE endpoint event");
            assertEquals(1, server.activeSseConnectionCount());

            final var client  = HttpClient.newHttpClient();
            final var postRes = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + endpointPath))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers
                                    .ofString("{\"jsonrpc\":\"2.0\",\"id\":99,\"method\":\"tools/list\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(202, postRes.statusCode());

            boolean receivedMessage = false;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("data: ") && line.contains("\"id\":99")) {
                    receivedMessage = true;
                    break;
                }
            }
            assertTrue(receivedMessage, "Expected JSON-RPC response over SSE stream");
        }

        final long deadline = System.currentTimeMillis() + 5000L;
        while (server.activeSseConnectionCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(150L);
        }
        assertEquals(0, server.activeSseConnectionCount(), "Disconnected SSE session should be evicted automatically");
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
