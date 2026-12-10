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
package com.osgifx.console.agent.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;

import com.osgifx.console.agent.provider.BundleStartTimeCalculator;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;

public class XBundleAdminDataFileTest {

    @TempDir
    Path tempDir;

    private ScheduledExecutorService executor;
    private BundleContext            agentContext;
    private XBundleAdmin             bundleAdmin;

    @BeforeEach
    public void setUp() {
        executor     = Executors.newSingleThreadScheduledExecutor();
        agentContext = mock(BundleContext.class);
        Bundle selfBundle = mock(Bundle.class);
        when(agentContext.getBundle()).thenReturn(selfBundle);
        when(agentContext.getBundles()).thenReturn(new Bundle[0]);
        BinaryCodec     codec   = new BinaryCodec(agentContext);
        SnapshotDecoder decoder = new SnapshotDecoder(codec);
        bundleAdmin = new XBundleAdmin(agentContext, new BundleStartTimeCalculator(agentContext), codec, decoder,
                                       executor);
    }

    @AfterEach
    public void tearDown() {
        executor.shutdownNow();
    }

    @Test
    public void testReadsValidFileWithinBundleDataRoot() throws Exception {
        Path dataRoot = Files.createDirectories(tempDir.resolve("bundle-data"));
        Path nested   = Files.createDirectories(dataRoot.resolve("state"));
        Path file     = nested.resolve("cache.txt");
        Files.write(file, "hello-bundle-data".getBytes(StandardCharsets.UTF_8));

        Bundle        targetBundle  = mock(Bundle.class);
        BundleContext targetContext = mock(BundleContext.class);
        when(agentContext.getBundle(10L)).thenReturn(targetBundle);
        when(targetBundle.getBundleContext()).thenReturn(targetContext);
        when(targetContext.getDataFile("")).thenReturn(dataRoot.toFile());
        when(targetContext.getDataFile("state/cache.txt")).thenReturn(file.toFile());

        assertEquals("hello-bundle-data", bundleAdmin.getDataFile(10L, "state/cache.txt"));
    }

    @Test
    public void testRejectsNullBlankAbsoluteAndTraversalFileNames() {
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, null));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, ""));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, "   "));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, "/etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, "\\Windows\\win.ini"));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, "../secret.txt"));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, "sub/../../secret.txt"));
        assertThrows(IllegalArgumentException.class, () -> bundleAdmin.getDataFile(10L, "bad\0name.txt"));
    }

    @Test
    public void testRejectsFileResolvedOutsideBundleDataRoot() throws Exception {
        Path dataRoot    = Files.createDirectories(tempDir.resolve("bundle-data"));
        Path outsideFile = tempDir.resolve("outside.txt");
        Files.write(outsideFile, "secret".getBytes(StandardCharsets.UTF_8));

        Bundle        targetBundle  = mock(Bundle.class);
        BundleContext targetContext = mock(BundleContext.class);
        when(agentContext.getBundle(10L)).thenReturn(targetBundle);
        when(targetBundle.getBundleContext()).thenReturn(targetContext);
        when(targetContext.getDataFile("")).thenReturn(dataRoot.toFile());
        when(targetContext.getDataFile("escaped.txt")).thenReturn(outsideFile.toFile());

        assertThrows(SecurityException.class, () -> bundleAdmin.getDataFile(10L, "escaped.txt"));
    }

    @Test
    public void testReturnsNullForMissingFileOrInactiveBundle() throws Exception {
        Path dataRoot = Files.createDirectories(tempDir.resolve("bundle-data"));
        File missing  = dataRoot.resolve("missing.txt").toFile();

        Bundle        targetBundle  = mock(Bundle.class);
        BundleContext targetContext = mock(BundleContext.class);
        when(agentContext.getBundle(10L)).thenReturn(targetBundle);
        when(targetBundle.getBundleContext()).thenReturn(targetContext);
        when(targetContext.getDataFile("")).thenReturn(dataRoot.toFile());
        when(targetContext.getDataFile("missing.txt")).thenReturn(missing);

        assertNull(bundleAdmin.getDataFile(10L, "missing.txt"));
        assertNull(bundleAdmin.getDataFile(999L, "missing.txt"));
    }
}
