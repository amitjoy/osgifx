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
package com.osgifx.console.ui.chaos.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.data.provider.DataProvider;

import javafx.collections.FXCollections;

public class TargetSelectorTest {

    @Test
    public void testProtectsSystemBundleAndFrameworkPrefixes() {
        final var dataProvider = mock(DataProvider.class);

        final var sysBundle   = bundle(0L, "system.bundle");
        final var osgiBundle  = bundle(1L, "org.osgi.util.promise");
        final var felixBundle = bundle(2L, "org.apache.felix.scr");
        final var agentBundle = bundle(3L, "com.osgifx.console.agent");
        final var appBundle   = bundle(10L, "com.acme.orders.service");

        final var felixComp = component(100L, "org.apache.felix.hc.core");
        final var appComp   = component(200L, "com.acme.orders.OrderProcessor");

        when(dataProvider.bundles()).thenReturn(
                FXCollections.observableArrayList(sysBundle, osgiBundle, felixBundle, agentBundle, appBundle));
        when(dataProvider.components()).thenReturn(FXCollections.observableArrayList(felixComp, appComp));

        final var config = new ChaosConfig();
        config.targetType  = ChaosConfig.TargetType.BOTH;
        config.concurrency = 10;

        final List<TargetSelector.Victim> victims = TargetSelector.selectVictims(config, dataProvider,
                Collections.emptySet());
        assertEquals(2, victims.size());
        assertTrue(victims.stream().anyMatch(v -> "com.acme.orders.service".equals(v.name)));
        assertTrue(victims.stream().anyMatch(v -> "com.acme.orders.OrderProcessor".equals(v.name)));
    }

    @Test
    public void testHonorsGlobInclusionExclusionActiveVictimsAndConcurrencyLimit() {
        final var dataProvider = mock(DataProvider.class);
        when(dataProvider.bundles()).thenReturn(FXCollections.observableArrayList(bundle(10L, "com.acme.billing.api"),
                bundle(11L, "com.acme.billing.impl"), bundle(12L, "com.acme.billing.internal"),
                bundle(13L, "org.other.library")));

        final var config = new ChaosConfig();
        config.targetType      = ChaosConfig.TargetType.BUNDLES;
        config.inclusionFilter = "com.acme.billing.*";
        config.exclusionFilter = "*.internal";
        config.concurrency     = 1;

        final var allMatching = TargetSelector.selectVictims(config, dataProvider, Set.of("10"), false);
        assertEquals(1, allMatching.size());
        assertEquals("com.acme.billing.impl", allMatching.get(0).name);

        final var capped = TargetSelector.selectVictims(config, dataProvider, Collections.emptySet(), true);
        assertEquals(1, capped.size());
        assertFalse("com.acme.billing.internal".equals(capped.get(0).name));
    }

    private static XBundleDTO bundle(final long id, final String bsn) {
        final var dto = new XBundleDTO();
        dto.id           = id;
        dto.symbolicName = bsn;
        return dto;
    }

    private static XComponentDTO component(final long id, final String name) {
        final var dto = new XComponentDTO();
        dto.id   = id;
        dto.name = name;
        return dto;
    }
}
