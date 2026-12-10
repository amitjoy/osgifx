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

import java.lang.reflect.Field;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.eclipse.fx.core.log.Logger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.JsonParser;

public class McpHttpServerStreamableHttpTest {

    private McpHttpServer server;
    private int           port;

    @BeforeEach
    public void setUp() throws Exception {
        try (var ss = new ServerSocket(0)) {
            port = ss.getLocalPort();
        }
        server = new McpHttpServer();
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
    public void testInitializeNotificationAndUnsupportedProtocolVersion() throws Exception {
        final var client  = HttpClient.newHttpClient();
        final var baseUri = URI.create("http://127.0.0.1:" + port + "/mcp");

        final var initBody = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}";
        final var initReq  = HttpRequest.newBuilder(baseUri).header("Content-Type", "application/json")
                .header("MCP-Protocol-Version", "2025-03-26").POST(HttpRequest.BodyPublishers.ofString(initBody))
                .build();
        final var initRes  = client.send(initReq, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, initRes.statusCode());
        final String sessionId = initRes.headers().firstValue("Mcp-Session-Id").orElse(null);
        assertNotNull(sessionId);
        assertEquals("2025-03-26", initRes.headers().firstValue("MCP-Protocol-Version").orElse(null));
        final var json = JsonParser.parseString(initRes.body()).getAsJsonObject();
        assertEquals("2025-03-26", json.getAsJsonObject("result").get("protocolVersion").getAsString());

        final var notifBody = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";
        final var notifReq  = HttpRequest.newBuilder(baseUri).header("Content-Type", "application/json")
                .header("Mcp-Session-Id", sessionId).POST(HttpRequest.BodyPublishers.ofString(notifBody)).build();
        final var notifRes  = client.send(notifReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(202, notifRes.statusCode());

        final var badVerReq = HttpRequest.newBuilder(baseUri).header("Content-Type", "application/json")
                .header("MCP-Protocol-Version", "1999-01-01")
                .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"))
                .build();
        final var badVerRes = client.send(badVerReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(400, badVerRes.statusCode());
        assertTrue(badVerRes.body().contains("Unsupported MCP-Protocol-Version"));

        final var delRes = client.send(HttpRequest.newBuilder(baseUri).DELETE().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(405, delRes.statusCode());

        final var notFoundRes = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/unknown")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(404, notFoundRes.statusCode());
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
