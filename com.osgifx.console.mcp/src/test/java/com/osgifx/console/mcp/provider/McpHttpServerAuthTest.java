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
import static org.junit.jupiter.api.Assertions.assertFalse;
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

public class McpHttpServerAuthTest {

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
        when(config.authToken()).thenReturn("s3cr3t-mcp-token");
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
    public void rejectsMissingMalformedAndWrongBearerTokensWithWwwAuthenticateAndAllowsValidToken() throws Exception {
        final var client  = HttpClient.newHttpClient();
        final var mcpUri  = URI.create("http://127.0.0.1:" + port + "/mcp");
        final var sseUri  = URI.create("http://127.0.0.1:" + port + "/sse");
        final var payload = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";

        assertTrue(server.isAuthEnabled());
        assertEquals(port, server.getPort());

        // 1. Missing Authorization header -> 401 + WWW-Authenticate
        final var noAuthRes = client.send(
                HttpRequest.newBuilder(mcpUri).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, noAuthRes.statusCode());
        assertTrue(noAuthRes.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));
        assertTrue(noAuthRes.body().contains("Unauthorized"));

        // 2. Non-Bearer scheme or wrong token -> 401
        final var basicRes = client.send(
                HttpRequest.newBuilder(mcpUri).header("Content-Type", "application/json")
                        .header("Authorization", "Basic dXNlcjpwYXNz")
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, basicRes.statusCode());

        final var wrongTokenRes = client.send(
                HttpRequest.newBuilder(mcpUri).header("Content-Type", "application/json")
                        .header("Authorization", "Bearer wrong-token")
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, wrongTokenRes.statusCode());

        // 3. Unauthenticated SSE stream attempt -> 401
        final var unauthSseRes = client.send(HttpRequest.newBuilder(sseUri).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(401, unauthSseRes.statusCode());

        // 4. CORS OPTIONS preflight remains allowed without Authorization header
        final var optionsRes = client.send(
                HttpRequest.newBuilder(mcpUri).header("Origin", "http://localhost:3000")
                        .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, optionsRes.statusCode());
        assertTrue(optionsRes.headers().firstValue("Access-Control-Expose-Headers").orElse("")
                .contains("WWW-Authenticate"));

        // 5. Valid Bearer token (including case-insensitive 'bearer' scheme per RFC 6750) -> 200
        final var validRes = client.send(
                HttpRequest.newBuilder(mcpUri).header("Content-Type", "application/json")
                        .header("Authorization", "bearer s3cr3t-mcp-token")
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, validRes.statusCode());
        assertTrue(validRes.body().contains("\"result\":{}"));

        // 6. Clearing token disables authentication
        server.setAuthToken("   ");
        assertFalse(server.isAuthEnabled());
        final var openRes = client.send(
                HttpRequest.newBuilder(mcpUri).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, openRes.statusCode());
    }

    @Test
    public void rotatingBearerTokenEvictsActiveSseConnections() throws Exception {
        try (Socket rawSocket = new Socket("127.0.0.1", port)) {
            rawSocket.setSoTimeout(5000);
            final OutputStream out = rawSocket.getOutputStream();
            out.write(("GET /sse HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nAuthorization: Bearer s3cr3t-mcp-token\r\nAccept: text/event-stream\r\n\r\n")
                            .getBytes(StandardCharsets.UTF_8));
            out.flush();

            final BufferedReader reader = new BufferedReader(
                    new InputStreamReader(rawSocket.getInputStream(), StandardCharsets.UTF_8));
            String endpointPath = null;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("data: /messages?sessionId=")) {
                    endpointPath = line.substring("data: ".length()).trim();
                    break;
                }
            }
            assertNotNull(endpointPath);
            assertEquals(1, server.activeSseConnectionCount());

            // Rotate token while SSE session is active -> existing stream must be closed
            server.setAuthToken("rotated-token-2");
            final long deadline = System.currentTimeMillis() + 5000L;
            while (server.activeSseConnectionCount() > 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(50L);
            }
            assertEquals(0, server.activeSseConnectionCount());
        }
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
