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
package com.osgifx.console.data.manager;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.RuntimeDTO;
import com.osgifx.console.agent.dto.XDmtNodeDTO;
import com.osgifx.console.agent.dto.XHeapUsageDTO;
import com.osgifx.console.agent.dto.XMemoryInfoDTO;
import com.osgifx.console.executor.Executor;
import com.osgifx.console.supervisor.Supervisor;

public class RuntimeDataProviderTest {

    private RuntimeDataProvider provider;
    private Executor            executor;

    @BeforeEach
    @SuppressWarnings("unchecked")
    public void setUp() throws Exception {
        provider = new RuntimeDataProvider();
        executor = mock(Executor.class);
        when(executor.supplyAsync(any(Supplier.class))).thenAnswer(inv -> {
            final Supplier<Object> supplier = inv.getArgument(0);
            return CompletableFuture.completedFuture(supplier.get());
        });
        setField(provider, "executor", executor);
    }

    @Test
    public void testAsyncQueriesReturnNullWithoutNpeWhenSupervisorIsUnbound() {
        assertNull(provider.memory());
        assertNull(provider.readDmtNode("."));
        assertNull(provider.readRuntimeDTO());
        assertNull(provider.heapUsage());
    }

    @Test
    public void testAsyncQueriesReturnNullWhenSupervisorHasNoConnectedAgent() throws Exception {
        final var supervisor = mock(Supervisor.class);
        when(supervisor.getAgent()).thenReturn(null);
        setField(provider, "supervisor", supervisor);

        assertNull(provider.memory());
        assertNull(provider.readDmtNode("."));
        assertNull(provider.readRuntimeDTO());
        assertNull(provider.heapUsage());
    }

    @Test
    public void testAsyncQueriesDelegateToConnectedAgent() throws Exception {
        final var supervisor = mock(Supervisor.class);
        final var agent      = mock(Agent.class);
        final var mem        = new XMemoryInfoDTO();
        final var dmt        = new XDmtNodeDTO();
        final var runtime    = new RuntimeDTO();
        final var heap       = new XHeapUsageDTO();

        when(supervisor.getAgent()).thenReturn(agent);
        when(agent.getMemoryInfo()).thenReturn(mem);
        when(agent.readDmtNode("./OSGi")).thenReturn(dmt);
        when(agent.getRuntimeDTO()).thenReturn(runtime);
        when(agent.getHeapUsage()).thenReturn(heap);
        setField(provider, "supervisor", supervisor);

        assertNotNull(provider.memory());
        assertSame(mem, provider.memory().get());
        assertSame(dmt, provider.readDmtNode("./OSGi").get());
        assertSame(runtime, provider.readRuntimeDTO().get());
        assertSame(heap, provider.heapUsage().get());
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
