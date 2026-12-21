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
package com.osgifx.console.mcp.tool;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.eclipse.fx.core.log.Logger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.ConfigValue;
import com.osgifx.console.agent.dto.DmtDataType;
import com.osgifx.console.agent.dto.XAttributeDefType;
import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XCdiContainerDTO;
import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.agent.dto.XConditionDTO;
import com.osgifx.console.agent.dto.XJaxRsComponentDTO;
import com.osgifx.console.agent.dto.XPackageDTO;
import com.osgifx.console.agent.dto.XPackageType;
import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.agent.dto.XRoleDTO;
import com.osgifx.console.agent.dto.XRoleDTO.Type;
import com.osgifx.console.agent.dto.XRuntimeCapabilityDTO;
import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.supervisor.Supervisor;

public class McpV3ToolsTest {

    private Supervisor    supervisor;
    private Agent         agent;
    private LoggerFactory loggerFactory;

    @BeforeEach
    public void setUp() {
        supervisor    = mock(Supervisor.class);
        agent         = mock(Agent.class);
        loggerFactory = mock(LoggerFactory.class);
        when(loggerFactory.createLogger(anyString())).thenReturn(mock(Logger.class));
        when(supervisor.getAgent()).thenReturn(agent);
    }

    @Test
    public void listToolsReturnV3SnapshotsAndHandleNullSupervisorGracefully() throws Exception {
        final var jaxrsDto = new XJaxRsComponentDTO();
        jaxrsDto.name = "OrderResource";
        when(agent.getJaxRsComponents()).thenReturn(List.of(jaxrsDto));

        final var cdiDto = new XCdiContainerDTO();
        cdiDto.id = "cdi-1";
        when(agent.getCdiContainers()).thenReturn(List.of(cdiDto));

        final var condDto = new XConditionDTO();
        condDto.identifier = "(osgi.condition.id=db.ready)";
        when(agent.getAllConditions()).thenReturn(List.of(condDto));

        final var capDto = new XRuntimeCapabilityDTO();
        capDto.id          = "SCR";
        capDto.isAvailable = true;
        when(agent.getRuntimeCapabilities()).thenReturn(List.of(capDto));

        assertEquals(1, ((List<?>) initTool(new GetJaxRsComponentsTool(), supervisor).execute(Map.of())).size());
        assertEquals(1, ((List<?>) initTool(new GetCdiContainersTool(), supervisor).execute(Map.of())).size());
        assertEquals(1, ((List<?>) initTool(new GetConditionsTool(), supervisor).execute(Map.of())).size());
        assertEquals(1, ((List<?>) initTool(new GetRuntimeCapabilitiesTool(), supervisor).execute(Map.of())).size());

        // Null supervisor safety check
        assertEquals(List.of(), initTool(new GetConditionsTool(), null).execute(Map.of()));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void injectAndRevokeMockConditionExtractFilterPropertiesAndNormalizeNumericValues() throws Exception {
        final var ok = okResult("Mocked");
        when(agent.injectMockCondition(anyString(), anyMap())).thenReturn(ok);
        when(agent.revokeMockCondition(anyString())).thenReturn(okResult("Revoked"));

        final var injectTool = initTool(new InjectMockConditionTool(), supervisor);
        final var revokeTool = initTool(new RevokeMockConditionTool(), supervisor);

        // 1. Compound LDAP filter auto-extracts equality attributes + overlays normalized JSON Double -> Integer
        injectTool.execute(Map.of(
                "identifier", "(&(osgi.condition.id=db.ready)(region=eu))",
                "properties", Map.of("service.ranking", Double.valueOf(42.0))));

        final ArgumentCaptor<Map<String, Object>> propsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(agent).injectMockCondition(eq("(&(osgi.condition.id=db.ready)(region=eu))"), propsCaptor.capture());
        assertEquals("db.ready", propsCaptor.getValue().get("osgi.condition.id"));
        assertEquals("eu", propsCaptor.getValue().get("region"));
        assertEquals(Integer.valueOf(42), propsCaptor.getValue().get("service.ranking"));

        // 2. Bare condition ID normalizes to (osgi.condition.id=...) on revoke
        revokeTool.execute(Map.of("identifier", "db.ready"));
        verify(agent).revokeMockCondition("(osgi.condition.id=db.ready)");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void createFactoryConfigurationCoercesWholeNumberJsonDoublesToIntegers() throws Exception {
        when(agent.createFactoryConfiguration(anyString(), anyList())).thenReturn(okResult("Factory created"));

        final var tool = initTool(new CreateFactoryConfigurationTool(), supervisor);
        final var res  = tool.execute(Map.of(
                "factoryPid", "com.example.worker",
                "properties", Map.of("port", Double.valueOf(8088.0), "ratio", Double.valueOf(0.75), "host", "0.0.0.0")));

        assertEquals("Factory created", res);

        final ArgumentCaptor<List<ConfigValue>> captor = ArgumentCaptor.forClass(List.class);
        verify(agent).createFactoryConfiguration(eq("com.example.worker"), captor.capture());

        final var portEntry = captor.getValue().stream().filter(c -> "port".equals(c.key)).findFirst().orElseThrow();
        assertEquals(XAttributeDefType.INTEGER, portEntry.type);
        assertEquals(Integer.valueOf(8088), portEntry.value);

        final var ratioEntry = captor.getValue().stream().filter(c -> "ratio".equals(c.key)).findFirst().orElseThrow();
        assertEquals(XAttributeDefType.DOUBLE, ratioEntry.type);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void listPackagesFlagsDuplicateSplitPackageExports() throws Exception {
        final var b1 = new XBundleDTO();
        b1.id               = 1L;
        b1.symbolicName     = "bundle.one";
        b1.exportedPackages = List.of(pkg("com.split.pkg", "1.0.0"), pkg("com.unique.pkg", "1.0.0"));

        final var b2 = new XBundleDTO();
        b2.id               = 2L;
        b2.symbolicName     = "bundle.two";
        b2.exportedPackages = List.of(pkg("com.split.pkg", "1.0.0"));

        when(agent.getAllBundles()).thenReturn(List.of(b1, b2));

        final var tool           = initTool(new GetPackagesTool(), supervisor);
        final var duplicatesOnly = (List<Map<String, Object>>) tool.execute(Map.of("duplicatesOnly", Boolean.TRUE));
        assertEquals(1, duplicatesOnly.size());
        assertEquals("com.split.pkg", duplicatesOnly.get(0).get("name"));
        assertEquals(Boolean.TRUE, duplicatesOnly.get(0).get("isDuplicateExport"));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void diagnosticThreadDumpHeapDumpSnapshotDmtAndRoleToolsWorkEndToEnd() throws Exception {
        // 1. Thread dump (both GZIP stream decompression and local save)
        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (var gos = new GZIPOutputStream(baos)) {
            gos.write("\"main\" #1 prio=5 RUNNABLE".getBytes(UTF_8));
        }
        when(agent.threadDump()).thenReturn(baos.toByteArray());
        when(agent.createThreadDumpLocally("/tmp/dump.tdump.gz")).thenReturn("/tmp/dump.tdump.gz");

        final var tdTool = initTool(new CaptureThreadDumpTool(), supervisor);
        assertTrue(((String) tdTool.execute(Map.of())).contains("\"main\" #1 prio=5 RUNNABLE"));
        assertTrue(((String) tdTool.execute(Map.of("outputPath", "/tmp/dump.tdump.gz"))).contains("/tmp/dump.tdump.gz"));

        // 2. Diagnostic size estimation & local heapdump/snapshot capture
        when(agent.estimateHeapdumpSize()).thenReturn(1024L);
        when(agent.estimateSnapshotSize()).thenReturn(2048L);
        when(agent.estimateThreadDumpSize()).thenReturn(512L);
        when(agent.createHeapdumpLocally("/tmp/heap.hprof.gz")).thenReturn("/tmp/heap.hprof.gz");
        when(agent.createSnapshotLocally("/tmp/snap.json")).thenReturn("/tmp/snap.json");

        final var sizes = (Map<String, Object>) initTool(new EstimateDiagnosticSizesTool(), supervisor)
                .execute(Map.of());
        assertEquals(1024L, sizes.get("estimatedCompressedHeapdumpBytes"));
        assertTrue(((String) initTool(new CaptureHeapDumpTool(), supervisor)
                .execute(Map.of("outputPath", "/tmp/heap.hprof.gz"))).contains("/tmp/heap.hprof.gz"));
        assertTrue(((String) initTool(new CreateSnapshotLocallyTool(), supervisor)
                .execute(Map.of("outputPath", "/tmp/snap.json"))).contains("/tmp/snap.json"));

        // 3. DMT update
        when(agent.updateDmtNode("./OSGi/Port", Integer.valueOf(8443), DmtDataType.INTEGER))
                .thenReturn(okResult("DMT updated"));
        assertEquals("DMT updated", initTool(new UpdateDmtNodeTool(), supervisor)
                .execute(Map.of("uri", "./OSGi/Port", "value", Double.valueOf(8443.0), "format", "integer")));

        // 4. UserAdmin role create, update (preserving existing group members), and remove
        when(agent.createRole("ops-admins", Type.GROUP)).thenReturn(okResult("Created"));
        when(agent.removeRole("ops-admins")).thenReturn(okResult("Removed"));

        final var existingGroup = new XRoleDTO();
        existingGroup.name = "ops-admins";
        existingGroup.type = Type.GROUP;
        final var alice = new XRoleDTO();
        alice.name                 = "alice";
        existingGroup.basicMembers = List.of(alice);
        when(agent.getAllRoles()).thenReturn(List.of(existingGroup));
        when(agent.updateRole(any(XRoleDTO.class))).thenReturn(okResult("Updated"));

        assertEquals("Created", initTool(new CreateRoleTool(), supervisor)
                .execute(Map.of("name", "ops-admins", "type", "group")));
        assertEquals("Updated", initTool(new UpdateRoleTool(), supervisor)
                .execute(Map.of("name", "ops-admins", "properties", Map.of("department", "platform"))));

        final var roleCaptor = ArgumentCaptor.forClass(XRoleDTO.class);
        verify(agent).updateRole(roleCaptor.capture());
        assertNull(roleCaptor.getValue().credentials);
        assertEquals(1, roleCaptor.getValue().basicMembers.size());
        assertEquals("alice", roleCaptor.getValue().basicMembers.get(0).name);

        assertEquals("Removed", initTool(new RemoveRoleTool(), supervisor)
                .execute(Map.of("name", "ops-admins")));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void blastRadiusAndActivationCascadeToolsResolveBundlesByIdOrSymbolicName() throws Exception {
        final var b1 = new XBundleDTO();
        b1.id           = 7L;
        b1.symbolicName = "com.example.core";
        b1.state        = "ACTIVE";
        when(agent.getAllBundles()).thenReturn(List.of(b1));
        when(agent.getAllComponents()).thenReturn(List.of(new XComponentDTO()));

        final var blastRes = (Map<String, Object>) initTool(new AnalyzeBlastRadiusTool(), supervisor)
                .execute(Map.of("targetType", "bundle", "target", "7", "action", "UNINSTALL"));
        assertNotNull(blastRes);
        assertEquals("com.example.core", blastRes.get("target"));
        assertEquals("UNINSTALL", blastRes.get("action"));

        final var cascadeRes = (Map<String, Object>) initTool(new AnalyzeActivationCascadeTool(), supervisor)
                .execute(Map.of("targetType", "bundle", "target", "com.example.core"));
        assertEquals("START", cascadeRes.get("action"));
    }

    private <T extends McpTool> T initTool(final T tool, final Supervisor sup) throws Exception {
        setField(tool, "supervisor", sup);
        setField(tool, "factory", loggerFactory);
        final Method activate = tool.getClass().getDeclaredMethod("activate");
        activate.setAccessible(true);
        activate.invoke(tool);
        return tool;
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static XPackageDTO pkg(final String name, final String version) {
        final var p = new XPackageDTO();
        p.name    = name;
        p.version = version;
        p.type    = XPackageType.EXPORT;
        return p;
    }

    private static XResultDTO okResult(final String response) {
        final var r = new XResultDTO();
        r.result   = XResultDTO.SUCCESS;
        r.response = response;
        return r;
    }
}
