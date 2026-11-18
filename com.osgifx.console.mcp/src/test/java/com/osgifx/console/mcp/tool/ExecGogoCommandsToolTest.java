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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.supervisor.Supervisor;

public class ExecGogoCommandsToolTest {

    private ExecGogoCommandsTool tool;
    private Supervisor           supervisor;
    private Agent                agent;

    @BeforeEach
    public void setUp() throws Exception {
        tool       = new ExecGogoCommandsTool();
        supervisor = mock(Supervisor.class);
        agent      = mock(Agent.class);
        setField(tool, "supervisor", supervisor);
    }

    @Test
    public void testAllowsReadOnlyDiagnosticCommands() {
        assertFalse(tool.isDangerous("lb"));
        assertFalse(tool.isDangerous("felix:lb -s"));
        assertFalse(tool.isDangerous("scr:list"));
        assertFalse(tool.isDangerous("scr:info com.example.MyComponent"));
        assertFalse(tool.isDangerous("headers 12"));
        assertFalse(tool.isDangerous("inspect capability service 0"));
        assertFalse(tool.isDangerous("osgifx:status"));
    }

    @Test
    public void testBlocksBareScopedAndChainedMutatingCommands() {
        assertTrue(tool.isDangerous(null));
        assertTrue(tool.isDangerous("   "));
        assertTrue(tool.isDangerous("stop 5"));
        assertTrue(tool.isDangerous("felix:stop 5"));
        assertTrue(tool.isDangerous("bundle:uninstall 7"));
        assertTrue(tool.isDangerous("install file:/tmp/evil.jar"));
        assertTrue(tool.isDangerous("scr:disable com.example.MyComponent"));
        assertTrue(tool.isDangerous("scr:enable com.example.MyComponent"));
        assertTrue(tool.isDangerous("osgifx:stopSocket"));
        assertTrue(tool.isDangerous("osgifx:stopMqtt"));
        assertTrue(tool.isDangerous("lb; stop 12"));
        assertTrue(tool.isDangerous("lb | uninstall 12"));
        assertTrue(tool.isDangerous("lb\nrefresh"));
        assertTrue(tool.isDangerous("{ start 4 }"));
    }

    @Test
    public void testHandlesUnboundSupervisorAndNullCommandGracefully() throws Exception {
        setField(tool, "supervisor", null);
        assertEquals("Error: Agent is not connected", tool.execute(Map.of("command", "lb")));
        assertEquals("Error: Command cannot be null or blank", tool.execute(Collections.emptyMap()));
        assertEquals("Error: Command cannot be null or blank", tool.execute(Map.of("command", "  ")));
    }

    @Test
    public void testBlocksDangerousCommandWithoutCallingAgent() throws Exception {
        when(supervisor.getAgent()).thenReturn(agent);

        final Object result = tool.execute(Map.of("command", "lb; scr:disable MyComp"));

        assertTrue(result.toString().startsWith("Error: Command blocked by safety policy."));
        verify(agent, never()).execGogoCommand("lb; scr:disable MyComp");
    }

    @Test
    public void testExecutesSafeDiagnosticCommandOnConnectedAgent() throws Exception {
        when(supervisor.getAgent()).thenReturn(agent);
        when(agent.execGogoCommand("scr:list")).thenReturn("[1] ACTIVE com.example.Foo");

        final Object result = tool.execute(Map.of("command", "scr:list"));

        assertEquals("[1] ACTIVE com.example.Foo", result);
        verify(agent).execGogoCommand("scr:list");
    }

    private static void setField(final Object target, final String name, final Object value) throws Exception {
        final Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
