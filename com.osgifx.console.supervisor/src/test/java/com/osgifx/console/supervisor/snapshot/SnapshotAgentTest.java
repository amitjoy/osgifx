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
package com.osgifx.console.supervisor.snapshot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.Gson;
import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XRuntimeCapabilityDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;
import com.osgifx.console.dto.SnapshotDTO;

public class SnapshotAgentTest {

    @TempDir
    Path tempDir;

    @Test
    public void testNullOrBlankLocationReturnsSafeEmptyResultsWithoutNpe() {
        final var agent  = new SnapshotAgent();
        final var config = mock(SnapshotAgent.Configuration.class);
        when(config.location()).thenReturn(null);

        agent.init(config);

        assertTrue(agent.getAllBundles().isEmpty());
        assertTrue(agent.getAllComponents().isEmpty());
        assertTrue(agent.getAllConfigurations().isEmpty());
        assertTrue(agent.getAllProperties().isEmpty());
        assertTrue(agent.getAllServices().isEmpty());
        assertTrue(agent.getAllThreads().isEmpty());
        assertTrue(agent.getAllRoles().isEmpty());
        assertTrue(agent.getAllHealthChecks().isEmpty());
        assertTrue(agent.getClassloaderLeaks().isEmpty());
        assertTrue(agent.getHttpComponents().isEmpty());
        assertTrue(agent.getJaxRsComponents().isEmpty());
        assertTrue(agent.getCdiContainers().isEmpty());
        assertTrue(agent.getBundleLoggerContexts().isEmpty());
        assertTrue(agent.getRuntimeCapabilities().isEmpty());
        assertTrue(agent.getAllConditions().isEmpty());
        assertNull(agent.readDmtNode("."));
        assertNull(agent.getMemoryInfo());
        assertNull(agent.getHeapUsage());
        assertNull(agent.getRuntimeDTO());
        assertNull(agent.bundle(1L));

        assertEquals(0, agent.bundles().length);
        assertEquals(0, agent.components().length);
        assertEquals(0, agent.services().length);
        assertEquals(0, agent.configurations().length);
        assertEquals(0, agent.conditions().length);
        assertEquals(0, agent.remoteServices().length);
    }

    @Test
    public void testValidSnapshotJsonLoadsAndDecodesBinarySnapshots() throws Exception {
        final var snapshot = new SnapshotDTO();
        final var bundle   = new XBundleDTO();
        bundle.id           = 7L;
        bundle.symbolicName = "com.example.demo";
        bundle.version      = "1.2.3";
        bundle.state        = "ACTIVE";
        snapshot.bundles    = List.of(bundle);

        final var cap = new XRuntimeCapabilityDTO();
        cap.id                       = "SCR";
        cap.name                     = "Declarative Services";
        cap.isAvailable              = true;
        snapshot.runtimeCapabilities = List.of(cap);

        final Path jsonFile = tempDir.resolve("snapshot.json");
        Files.writeString(jsonFile, new Gson().toJson(snapshot), StandardCharsets.UTF_8);

        final var agent  = new SnapshotAgent();
        final var config = mock(SnapshotAgent.Configuration.class);
        when(config.location()).thenReturn(jsonFile.toString());
        agent.init(config);

        assertEquals(1, agent.getAllBundles().size());
        assertEquals("com.example.demo", agent.getAllBundles().get(0).symbolicName);
        assertEquals(1, agent.getRuntimeCapabilities().size());
        assertEquals("SCR", agent.getRuntimeCapabilities().get(0).id);

        final var decoder = new SnapshotDecoder(new BinaryCodec());
        final var decoded = decoder.decodeList(agent.bundles(), XBundleDTO.class);
        assertEquals(1, decoded.size());
        assertEquals(7L, decoded.get(0).id);

        final var singleBundle = decoder.decode(agent.bundle(7L), XBundleDTO.class);
        assertNotNull(singleBundle);
        assertEquals("com.example.demo", singleBundle.symbolicName);
        assertNull(agent.bundle(999L));
    }
}
