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
package com.osgifx.console.itest.mcp;

import static com.osgifx.console.supervisor.factory.SupervisorFactory.SupervisorType.REMOTE_RPC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Hashtable;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.osgi.framework.BundleContext;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.test.common.annotation.InjectBundleContext;
import org.osgi.test.common.annotation.InjectService;
import org.osgi.test.common.service.ServiceAware;
import org.osgi.test.junit5.cm.ConfigurationExtension;
import org.osgi.test.junit5.context.BundleContextExtension;
import org.osgi.test.junit5.service.ServiceExtension;

import com.google.gson.JsonParser;
import com.osgifx.console.decompiler.FxDecompiler;
import com.osgifx.console.mcp.FxMcpServer;
import com.osgifx.console.mcp.data.McpDataProvider;
import com.osgifx.console.supervisor.SocketConnection;
import com.osgifx.console.supervisor.Supervisor;
import com.osgifx.console.supervisor.factory.SupervisorFactory;

@ExtendWith({ BundleContextExtension.class, ServiceExtension.class, ConfigurationExtension.class })
public class McpServerOSGiTest {

    private static final String MCP_SERVER_PID = "com.osgifx.console.mcp.provider.McpHttpServer";

    @InjectBundleContext
    BundleContext bc;

    @InjectService(timeout = 5_000)
    ConfigurationAdmin cm;

    @InjectService(timeout = 5_000)
    SupervisorFactory supervisorFactory;

    @InjectService(cardinality = 0)
    ServiceAware<Supervisor> supervisorAware;

    @InjectService(filter = "(osgi.command.scope=osgifx)", timeout = 5_000)
    Object agentCommand;

    @InjectService(timeout = 5_000)
    FxMcpServer mcpServer;

    @InjectService(timeout = 5_000)
    McpDataProvider mcpDataProvider;

    @AfterEach
    public void tearDown() throws Exception {
        mcpServer.stop();
        mcpServer.setAuthToken(null);
        invokeStopSocket();
        supervisorFactory.removeSupervisor(REMOTE_RPC);
        final long deadline = System.currentTimeMillis() + 5_000L;
        while (!supervisorAware.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        final Configuration cfg = cm.getConfiguration(MCP_SERVER_PID, "?");
        if (cfg != null && cfg.getProperties() != null) {
            cfg.delete();
        }
    }

    @Test
    public void mcpServerExposesBearerAuthAllV3ToolsResourcesAndPromptsOverLiveEquinoxAgent() throws Exception {
        bc.registerService(FxDecompiler.class, (_, className) -> "// decompiled " + className, null);

        final int agentPort = findFreePort();
        final int mcpPort   = findFreePort();

        // 1. Start live OSGi.fx Socket Agent and connect RpcSupervisor inside Equinox
        invokeStartSocket(Map.of("host", "127.0.0.1", "port", String.valueOf(agentPort)));

        supervisorFactory.createSupervisor(REMOTE_RPC);
        final Supervisor supervisor = supervisorAware.waitForService(5_000);
        assertNotNull(supervisor);

        final SocketConnection socketConn = SocketConnection.builder()
                .host("127.0.0.1")
                .port(agentPort)
                .timeout(5_000)
                .build();
        supervisor.connect(socketConn);

        // 2. Configure McpHttpServer on ephemeral port with Bearer token authentication
        final Configuration mcpCfg   = cm.getConfiguration(MCP_SERVER_PID, "?");
        final var           mcpProps = new Hashtable<String, Object>();
        mcpProps.put("port", mcpPort);
        mcpProps.put("authToken", "itest-bearer-988");
        mcpCfg.update(mcpProps);

        final long cfgDeadline = System.currentTimeMillis() + 5_000L;
        while ((mcpServer.getPort() != mcpPort || !mcpServer.isAuthEnabled())
                && System.currentTimeMillis() < cfgDeadline) {
            Thread.sleep(10L);
        }
        assertEquals(mcpPort, mcpServer.getPort());
        assertTrue(mcpServer.isAuthEnabled());

        // Wait until SCR binds all 59 McpTool DS components and registers built-in resources/prompts
        final long toolsDeadline = System.currentTimeMillis() + 5_000L;
        while ((mcpDataProvider.tools().size() < 59 || mcpDataProvider.resources().size() < 25
                || mcpDataProvider.prompts().size() < 4) && System.currentTimeMillis() < toolsDeadline) {
            Thread.sleep(10L);
        }
        assertEquals(59, mcpDataProvider.tools().size(),
                "Expected all 59 registered MCP tools, found: " + mcpDataProvider.tools().size());
        assertEquals(25, mcpDataProvider.resources().size(),
                "Expected 25 registered MCP resources/templates (18 static + 7 templates)");
        assertEquals(4, mcpDataProvider.prompts().size(), "Expected 4 registered MCP prompts");

        mcpServer.start();
        try {
            final var client  = HttpClient.newHttpClient();
            final var baseUri = URI.create("http://127.0.0.1:" + mcpPort + "/mcp");

            // 3. Unauthenticated request must return 401 + WWW-Authenticate
            final var unauthRes = client.send(
                    HttpRequest.newBuilder(baseUri)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, unauthRes.statusCode());
            assertTrue(unauthRes.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));

            // 4. Authenticated initialize advertises tools, resources, and prompts
            final var initJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-11-25\"}}");
            final var caps = JsonParser.parseString(initJson).getAsJsonObject()
                    .getAsJsonObject("result").getAsJsonObject("capabilities");
            assertTrue(caps.has("tools"));
            assertTrue(caps.has("resources"));
            assertTrue(caps.has("prompts"));

            // 5. Inject a mock OSGi R8 condition via MCP tool, read it via osgifx://conditions resource, then revoke it
            final var injectJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\","
                            + "\"params\":{\"name\":\"inject_mock_condition\",\"arguments\":{\"identifier\":\"(osgi.condition.id=itest.ready)\"}}}");
            assertTrue(injectJson.contains("successfully mocked"));

            final var conditionsResourceJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://conditions\"}}");
            assertTrue(conditionsResourceJson.contains("itest.ready"));
            assertTrue(conditionsResourceJson.contains("MOCKED"));

            final var revokeJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\","
                            + "\"params\":{\"name\":\"revoke_mock_condition\",\"arguments\":{\"identifier\":\"itest.ready\"}}}");
            assertTrue(revokeJson.contains("revoked"));

            // 6. Run live blast-radius analysis and runtime capabilities check over Equinox
            final var blastJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\","
                            + "\"params\":{\"name\":\"analyze_blast_radius\",\"arguments\":{\"targetType\":\"bundle\",\"target\":\"com.osgifx.console.supervisor\"}}}");
            assertFalse(blastJson.contains("\"isError\":true"));
            assertTrue(blastJson.contains("com.osgifx.console.mcp"));

            final var capsToolJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
                            + "\"params\":{\"name\":\"get_runtime_capabilities\",\"arguments\":{}}}");
            assertTrue(capsToolJson.contains("SCR"));

            // 7. Read static & templated osgifx:// resources (bundles, packages, configurations, properties) & fetch prompt
            final var bundlesResJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://bundles\"}}");
            assertTrue(bundlesResJson.contains("com.osgifx.console.mcp"));

            final var pkgTmplJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://packages/com.osgifx.console.mcp\"}}");
            assertTrue(pkgTmplJson.contains("1.1.0"));

            final var cfgTmplJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://configurations/"
                            + MCP_SERVER_PID + "\"}}");
            assertTrue(cfgTmplJson.contains(MCP_SERVER_PID));

            final var propTmplJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://properties/java.specification.version\"}}");
            assertTrue(propTmplJson.contains("25"));

            final var promptResJson = sendMcp(client, baseUri,
                    "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"prompts/get\","
                            + "\"params\":{\"name\":\"assess_change_impact\",\"arguments\":{\"targetType\":\"bundle\",\"target\":\"com.osgifx.console.supervisor\"}}}");
            assertTrue(promptResJson.contains("analyze_blast_radius"));
        } finally {
            supervisor.disconnect();
        }
    }

    private static String sendMcp(final HttpClient client, final URI uri, final String body) throws Exception {
        final var res = client.send(
                HttpRequest.newBuilder(uri)
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer itest-bearer-988")
                        .header("MCP-Protocol-Version", "2025-11-25")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, res.statusCode());
        return res.body();
    }

    private static int findFreePort() throws Exception {
        try (var ss = new ServerSocket(0)) {
            return ss.getLocalPort();
        }
    }

    private void invokeStartSocket(final Map<String, String> config) throws Exception {
        final Method m = agentCommand.getClass().getMethod("startSocket", Map.class);
        m.invoke(agentCommand, config);
    }

    private void invokeStopSocket() throws Exception {
        final Method m = agentCommand.getClass().getMethod("stopSocket");
        m.invoke(agentCommand);
    }
}
