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
package com.osgifx.console.agent.redirector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.di.DI;
import com.osgifx.console.agent.provider.AgentServer;
import com.osgifx.console.supervisor.Supervisor;

public class RedirectOutputTest {

    @AfterEach
    public void tearDown() {
        RedirectOutput.shutdownTimer();
    }

    @Test
    public void testWriteAndFlushForwardsOutputToSupervisorAndStripsPrompt() throws Exception {
        DI          di         = new DI();
        AgentServer server     = new AgentServer(di, AgentServer.RpcType.SOCKET_RPC);
        Supervisor  supervisor = mock(Supervisor.class);
        server.setSupervisor(supervisor);

        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        try (RedirectOutput redirect = new RedirectOutput(Collections.singletonList(server),
                                                          new PrintStream(raw, true, "UTF-8"), false)) {
            byte[] payload = "bundle-active".getBytes(StandardCharsets.UTF_8);
            redirect.write(payload, 0, payload.length);
            redirect.flush();

            verify(supervisor).stdout("bundle-active");
            assertEquals("bundle-active", redirect.getLastOutput());
        }
    }

    @Test
    public void testStderrForwardingAndShutdownTimerReinitialization() throws Exception {
        DI          di         = new DI();
        AgentServer server     = new AgentServer(di, AgentServer.RpcType.SOCKET_RPC);
        Supervisor  supervisor = mock(Supervisor.class);
        server.setSupervisor(supervisor);

        try (RedirectOutput errRedirect = new RedirectOutput(Collections.singletonList(server), null, true)) {
            byte[] payload = "boom".getBytes(StandardCharsets.UTF_8);
            errRedirect.write(payload, 0, payload.length);
            errRedirect.flush();
            verify(supervisor).stderr("boom");
        }

        RedirectOutput.shutdownTimer();

        // Ensure timer can be re-created lazily after shutdownTimer()
        try (RedirectOutput second = new RedirectOutput(Collections.singletonList(server), null, false)) {
            byte[] payload = "restarted".getBytes(StandardCharsets.UTF_8);
            second.write(payload, 0, payload.length);
            second.flush();
            verify(supervisor).stdout("restarted");
        }
    }

    @Test
    public void testRecursionGuardPreventsInfiniteLoop() throws Exception {
        DI                    di     = new DI();
        AgentServer           server = new AgentServer(di, AgentServer.RpcType.SOCKET_RPC);
        ByteArrayOutputStream sink   = new ByteArrayOutputStream();
        final RedirectOutput[] holder = new RedirectOutput[1];

        PrintStream reentrantOut = new PrintStream(new OutputStream() {
            private boolean triggered;

            @Override
            public void write(final int b) {
                sink.write(b);
            }

            @Override
            public void write(final byte[] b, final int off, final int len) {
                sink.write(b, off, len);
                if (!triggered && holder[0] != null) {
                    triggered = true;
                    byte[] nested = "nested".getBytes(StandardCharsets.UTF_8);
                    holder[0].write(nested, 0, nested.length);
                }
            }
        });

        // Trigger recursion inside ON_STACK by invoking nested write during flush/write
        holder[0] = new RedirectOutput(Collections.singletonList(server), reentrantOut, false);
        Supervisor supervisor = mock(Supervisor.class);
        org.mockito.Mockito.doAnswer(inv -> {
            byte[] nested = "inside-flush".getBytes(StandardCharsets.UTF_8);
            holder[0].write(nested, 0, nested.length);
            return null;
        }).when(supervisor).stdout("outer");
        server.setSupervisor(supervisor);

        byte[] outer = "outer".getBytes(StandardCharsets.UTF_8);
        holder[0].write(outer, 0, outer.length);
        holder[0].flush();
        holder[0].close();

        String captured = new String(sink.toByteArray(), StandardCharsets.UTF_8);
        assertTrue(captured.contains("outer"));
    }
}
