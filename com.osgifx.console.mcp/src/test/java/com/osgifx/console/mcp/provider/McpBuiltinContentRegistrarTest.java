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

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Field;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.framework.wiring.dto.BundleRevisionDTO;

import com.google.gson.JsonParser;
import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.agent.dto.XConditionDTO;
import com.osgifx.console.agent.dto.XConfigurationDTO;
import com.osgifx.console.agent.dto.XPackageDTO;
import com.osgifx.console.agent.dto.XPackageType;
import com.osgifx.console.agent.dto.XPropertyDTO;
import com.osgifx.console.agent.dto.XPropertyDTO.XPropertyType;
import com.osgifx.console.agent.dto.XServiceDTO;
import com.osgifx.console.supervisor.Supervisor;

public class McpBuiltinContentRegistrarTest {

    private McpServerProvider          mcpProvider;
    private McpBuiltinContentRegistrar registrar;
    private Agent                      agent;

    @BeforeEach
    public void setUp() throws Exception {
        mcpProvider = new McpServerProvider();
        registrar   = new McpBuiltinContentRegistrar();
        agent       = mock(Agent.class);

        final var supervisor = mock(Supervisor.class);
        when(supervisor.getAgent()).thenReturn(agent);

        setField(registrar, "mcpProvider", mcpProvider);
        setField(registrar, "supervisor", supervisor);
        registrar.activate(null);
    }

    @Test
    public void registersBuiltinResourcesLogDecoderTemplatesAndDiagnosticPrompts() throws Exception {
        // 1. Verify binary flight-recorder log decoding on osgifx://logs
        final byte[] msgBytes = "Database pool initialized".getBytes(UTF_8);
        final byte[] excBytes = "java.sql.SQLException: timeout".getBytes(UTF_8);
        final var    baos     = new ByteArrayOutputStream();
        try (var dos = new DataOutputStream(baos)) {
            dos.writeLong(1_765_000_123_000L);
            dos.writeLong(14L);
            dos.writeInt(1); // ERROR
            dos.writeInt(msgBytes.length);
            dos.writeInt(excBytes.length);
            dos.write(msgBytes);
            dos.write(excBytes);
        }
        when(agent.getLogSnapshot(200)).thenReturn(baos.toByteArray());

        final var logsJson = JsonParser
                .parseString(mcpProvider.getServer().handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://logs\"}}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("contents").get(0).getAsJsonObject()
                .get("text").getAsString();
        assertTrue(logsJson.contains("\"level\":\"ERROR\""));
        assertTrue(logsJson.contains("Database pool initialized"));
        assertTrue(logsJson.contains("java.sql.SQLException: timeout"));

        // 2. Verify all 18 static resources and 7 URI templates are advertised
        final var resourcesList = JsonParser
                .parseString(mcpProvider.getServer().handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"resources/list\"}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("resources");
        assertEquals(18, resourcesList.size());

        final var templatesList = JsonParser
                .parseString(mcpProvider.getServer().handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"resources/templates/list\"}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("resourceTemplates");
        assertEquals(7, templatesList.size());

        // 3. Verify templated bundle, package, component, service, configuration, condition, and property resources
        final var exportedPkg = new XPackageDTO();
        exportedPkg.name    = "com.example.order.api";
        exportedPkg.version = "1.2.0";
        exportedPkg.type    = XPackageType.EXPORT;

        final var b5 = new XBundleDTO();
        b5.id               = 5L;
        b5.symbolicName     = "com.example.order";
        b5.exportedPackages = List.of(exportedPkg);
        when(agent.getAllBundles()).thenReturn(List.of(b5));
        when(agent.getBundleRevisons(5L)).thenReturn(List.of(new BundleRevisionDTO()));

        final var comp = new XComponentDTO();
        comp.name  = "com.example.order.OrderComponent";
        comp.state = "UNSATISFIED_REFERENCE";
        when(agent.getAllComponents()).thenReturn(List.of(comp));

        final var svc = new XServiceDTO();
        svc.id    = 77L;
        svc.types = List.of("com.example.order.api.OrderService");
        when(agent.getAllServices()).thenReturn(List.of(svc));

        final var cfg = new XConfigurationDTO();
        cfg.pid        = "com.example.worker~1";
        cfg.factoryPid = "com.example.worker";
        when(agent.getAllConfigurations()).thenReturn(List.of(cfg));

        final var cond = new XConditionDTO();
        cond.identifier = "(osgi.condition.id=order.ready)";
        when(agent.getAllConditions()).thenReturn(List.of(cond));

        final var prop = new XPropertyDTO();
        prop.name  = "org.osgi.service.http.port";
        prop.value = "8080";
        prop.type  = XPropertyType.FRAMEWORK;
        when(agent.getAllProperties()).thenReturn(List.of(prop));

        final var bundleDetailJson = readResourceText("osgifx://bundles/5");
        assertTrue(bundleDetailJson.contains("com.example.order"));

        final var packagesJson = readResourceText("osgifx://packages");
        assertTrue(packagesJson.contains("com.example.order.api"));

        final var pkgDetailJson = readResourceText("osgifx://packages/com.example.order.api");
        assertTrue(pkgDetailJson.contains("1.2.0"));

        final var compDetailJson = readResourceText("osgifx://components/com.example.order.OrderComponent");
        assertTrue(compDetailJson.contains("UNSATISFIED_REFERENCE"));

        final var svcDetailJson = readResourceText("osgifx://services/77");
        assertTrue(svcDetailJson.contains("OrderService"));

        final var cfgExactJson = readResourceText("osgifx://configurations/com.example.worker~1");
        assertTrue(cfgExactJson.contains("com.example.worker~1"));

        final var cfgFactoryJson = readResourceText("osgifx://configurations/com.example.worker");
        assertTrue(cfgFactoryJson.contains("com.example.worker~1"));

        final var condBareJson = readResourceText("osgifx://conditions/order.ready");
        assertTrue(condBareJson.contains("(osgi.condition.id=order.ready)"));

        final var propsAllJson = readResourceText("osgifx://properties");
        assertTrue(propsAllJson.contains("org.osgi.service.http.port"));

        final var propSingleJson = readResourceText("osgifx://properties/org.osgi.service.http.port");
        assertTrue(propSingleJson.contains("8080"));

        // 3. Verify all 4 built-in diagnostic prompts are registered and executable
        final var promptsList = JsonParser
                .parseString(mcpProvider.getServer().handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"prompts/list\"}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("prompts");
        assertEquals(4, promptsList.size());

        final var triagePrompt = JsonParser
                .parseString(mcpProvider.getServer().handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"prompts/get\",\"params\":{\"name\":\"runtime_health_triage\",\"arguments\":{\"focusArea\":\"jaxrs\"}}}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("messages").get(0).getAsJsonObject()
                .getAsJsonObject("content").get("text").getAsString();
        assertTrue(triagePrompt.contains("osgifx://capabilities"));
        assertTrue(triagePrompt.contains("jaxrs"));

        // 4. Verify McpDataProvider exposes both static resources + URI templates (25) and prompts (4) for the UI
        final var uiResources = mcpProvider.resources();
        assertEquals(25, uiResources.size());
        assertEquals(18, uiResources.stream().filter(r -> !r.isTemplate).count());
        assertEquals(7, uiResources.stream().filter(r -> r.isTemplate).count());

        final var uiPrompts = mcpProvider.prompts();
        assertEquals(4, uiPrompts.size());
        final var impactPrompt = uiPrompts.stream().filter(p -> "assess_change_impact".equals(p.name)).findFirst()
                .orElseThrow();
        assertEquals(3, impactPrompt.arguments.size());
        assertTrue(impactPrompt.arguments.get(0).required);
        assertTrue(impactPrompt.arguments.get(1).required);
        assertTrue(!impactPrompt.arguments.get(2).required);

        registrar.deactivate();
        assertEquals(0, mcpProvider.resources().size());
        assertEquals(0, mcpProvider.prompts().size());
    }

    private String readResourceText(final String uri) {
        return JsonParser
                .parseString(mcpProvider.getServer().handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":99,\"method\":\"resources/read\",\"params\":{\"uri\":\"" + uri
                                + "\"}}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("contents").get(0).getAsJsonObject()
                .get("text").getAsString();
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
