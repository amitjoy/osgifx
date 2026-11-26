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
import static org.osgi.framework.Constants.OBJECTCLASS;
import static org.osgi.framework.Constants.SERVICE_ID;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;

import com.osgifx.console.agent.dto.XServiceDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;

public class XServiceAdminTest {

    private ScheduledExecutorService executor;

    @BeforeEach
    public void setUp() {
        executor = Executors.newSingleThreadScheduledExecutor();
    }

    @AfterEach
    public void tearDown() {
        executor.shutdownNow();
    }

    @Test
    public void testArrayToStringFormatsPrimitiveObjectAndNullValues() {
        assertEquals("", XServiceAdmin.arrayToString(null));
        assertEquals("plain", XServiceAdmin.arrayToString("plain"));
        assertEquals("42", XServiceAdmin.arrayToString(Integer.valueOf(42)));
        assertEquals("[a, b]", XServiceAdmin.arrayToString(new String[] { "a", "b" }));
        assertEquals("[[x, y], [z]]",
                XServiceAdmin.arrayToString(new Object[] { new String[] { "x", "y" }, new String[] { "z" } }));
        assertEquals("[1, 2, 3]", XServiceAdmin.arrayToString(new int[] { 1, 2, 3 }));
        assertEquals("[10, 20]", XServiceAdmin.arrayToString(new long[] { 10L, 20L }));
        assertEquals("[true, false]", XServiceAdmin.arrayToString(new boolean[] { true, false }));
        assertEquals("[1.5, 2.5]", XServiceAdmin.arrayToString(new double[] { 1.5d, 2.5d }));
        assertEquals("[3.0, 4.0]", XServiceAdmin.arrayToString(new float[] { 3.0f, 4.0f }));
        assertEquals("[7, 8]", XServiceAdmin.arrayToString(new short[] { 7, 8 }));
        assertEquals("[9, 10]", XServiceAdmin.arrayToString(new byte[] { 9, 10 }));
        assertEquals("[O, K]", XServiceAdmin.arrayToString(new char[] { 'O', 'K' }));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testMapFormatsServicePropertiesAndUsingBundles() throws Exception {
        BundleContext       context    = mock(BundleContext.class);
        Bundle              regBundle  = mock(Bundle.class);
        Bundle              userBundle = mock(Bundle.class);
        ServiceReference<?> ref        = mock(ServiceReference.class);

        when(regBundle.getBundleId()).thenReturn(3L);
        when(regBundle.getSymbolicName()).thenReturn("com.example.provider");
        when(userBundle.getBundleId()).thenReturn(8L);
        when(userBundle.getSymbolicName()).thenReturn("com.example.consumer");
        when(context.getBundle(3L)).thenReturn(regBundle);
        when(context.getBundle(8L)).thenReturn(userBundle);

        when(ref.getBundle()).thenReturn(regBundle);
        when(ref.getPropertyKeys()).thenReturn(new String[] { SERVICE_ID, OBJECTCLASS, "ports" });
        when(ref.getProperty(SERVICE_ID)).thenReturn(Long.valueOf(101L));
        when(ref.getProperty(OBJECTCLASS)).thenReturn(new String[] { "com.example.MyService" });
        when(ref.getProperty("ports")).thenReturn(new int[] { 8080, 8443 });
        when(ref.getUsingBundles()).thenReturn(new Bundle[] { userBundle });
        when(context.getAllServiceReferences(null, null)).thenReturn(new ServiceReference<?>[] { ref });

        BinaryCodec     codec   = new BinaryCodec(context);
        SnapshotDecoder decoder = new SnapshotDecoder(codec);
        XServiceAdmin   admin   = new XServiceAdmin(context, codec, decoder, executor);

        List<XServiceDTO> services = admin.map();
        assertEquals(1, services.size());

        XServiceDTO dto = services.get(0);
        assertEquals(101L, dto.id);
        assertEquals("com.example.provider", dto.registeringBundle);
        assertEquals("[8080, 8443]", dto.properties.get("ports"));
        assertEquals(1, dto.usingBundles.size());
        assertEquals("com.example.consumer", dto.usingBundles.get(0).symbolicName);
    }
}
