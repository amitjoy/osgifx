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
package com.osgifx.console.agent.handler;

import static com.osgifx.console.agent.provider.AgentServer.PROPERTY_ENABLE_EVENTING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.osgi.framework.BundleContext;
import org.osgi.service.event.Event;

import com.osgifx.console.agent.di.DI;
import com.osgifx.console.agent.dto.XEventDTO;
import com.osgifx.console.supervisor.Supervisor;

public class OSGiEventHandlerTest {

    @AfterEach
    public void tearDown() {
        System.clearProperty(PROPERTY_ENABLE_EVENTING);
    }

    @Test
    public void testDiCreatesIndependentHandlerInstancesWithoutGlobalSupervisorBinding() throws Exception {
        final BundleContext context = mock(BundleContext.class);
        final DI            di      = new DI();
        di.bindInstance(BundleContext.class, context);

        final OSGiEventHandler handlerA = di.getInstance(OSGiEventHandler.class);
        final OSGiEventHandler handlerB = di.getInstance(OSGiEventHandler.class);
        assertNotSame(handlerA, handlerB);

        final Supervisor supervisorA = mock(Supervisor.class);
        final Supervisor supervisorB = mock(Supervisor.class);
        handlerA.setSupervisor(supervisorA);
        handlerB.setSupervisor(supervisorB);

        System.setProperty(PROPERTY_ENABLE_EVENTING, "true");
        final Map<String, Object> props = new HashMap<>();
        props.put("ports", new int[] { 1729, 8080 });
        final Event event = new Event("com/osgifx/test", props);

        handlerA.handleEvent(event);

        final ArgumentCaptor<XEventDTO> captor = ArgumentCaptor.forClass(XEventDTO.class);
        verify(supervisorA).onOSGiEvent(captor.capture());
        verify(supervisorB, never()).onOSGiEvent(any(XEventDTO.class));
        assertEquals("com/osgifx/test", captor.getValue().topic);
        assertEquals("[1729, 8080]", captor.getValue().properties.get("ports"));
    }

    @Test
    public void testHandleEventIsNoOpWhenSupervisorIsUnset() {
        final BundleContext    context = mock(BundleContext.class);
        final OSGiEventHandler handler = new OSGiEventHandler(context);
        System.setProperty(PROPERTY_ENABLE_EVENTING, "true");

        handler.handleEvent(new Event("com/osgifx/unset", new HashMap<String, Object>()));
    }
}
