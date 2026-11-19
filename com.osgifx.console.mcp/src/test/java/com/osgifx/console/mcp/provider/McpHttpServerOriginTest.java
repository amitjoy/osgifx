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

public class McpHttpServerOriginTest {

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
    public void testLoopbackOriginsAllowedAndLookalikeDomainsRejected() {
        assertTrue(server.isOriginAllowed(null));
        assertTrue(server.isOriginAllowed("http://localhost"));
        assertTrue(server.isOriginAllowed("http://localhost:8080"));
        assertTrue(server.isOriginAllowed("https://127.0.0.1:3000"));
        assertTrue(server.isOriginAllowed("http://[::1]:8080"));

        assertFalse(server.isOriginAllowed("null"));
        assertFalse(server.isOriginAllowed("http://localhost.attacker.example"));
        assertFalse(server.isOriginAllowed("https://127.0.0.1.evil.tld"));
        assertFalse(server.isOriginAllowed("http://evil@localhost:8080"));
        assertFalse(server.isOriginAllowed("ftp://localhost"));
        assertFalse(server.isOriginAllowed("not a uri"));
    }

    @Test
    public void testHttpRequestsEnforceOriginAllowlistAndCorsHeaders() throws Exception {
        final var client = HttpClient.newHttpClient();

        final var evilReq = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .header("Origin", "http://localhost.attacker.example")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        final var evilRes = client.send(evilReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(403, evilRes.statusCode());
        assertTrue(evilRes.headers().firstValue("Access-Control-Allow-Origin").isEmpty());

        final var validReq = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .header("Origin", "http://localhost:5173").method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        final var validRes = client.send(validReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, validRes.statusCode());
        assertEquals("http://localhost:5173",
                validRes.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
        assertEquals("Origin", validRes.headers().firstValue("Vary").orElse(null));

        final var noOriginReq = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        final var noOriginRes = client.send(noOriginReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, noOriginRes.statusCode());
        assertTrue(noOriginRes.headers().firstValue("Access-Control-Allow-Origin").isEmpty());
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
