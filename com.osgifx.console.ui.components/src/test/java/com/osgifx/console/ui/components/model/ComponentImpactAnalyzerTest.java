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
package com.osgifx.console.ui.components.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.agent.dto.XReferenceDTO;
import com.osgifx.console.agent.dto.XSatisfiedReferenceDTO;

public class ComponentImpactAnalyzerTest {

    @Test
    public void testDisableImpactDistinguishesSoleProviderDeactivationFromAlternateProviderUnbind() {
        final var primaryProvider = new XComponentDTO();
        primaryProvider.id                = 1L;
        primaryProvider.name              = "com.acme.auth.PrimaryAuth";
        primaryProvider.state             = "ACTIVE";
        primaryProvider.serviceInterfaces = List.of("com.acme.auth.AuthService");

        final var consumer = new XComponentDTO();
        consumer.id    = 2L;
        consumer.name  = "com.acme.api.Gateway";
        consumer.state = "ACTIVE";

        final var refDef = new XReferenceDTO();
        refDef.name          = "auth";
        refDef.interfaceName = "com.acme.auth.AuthService";
        refDef.cardinality   = "1..1";
        consumer.references  = List.of(refDef);

        final var satRef = new XSatisfiedReferenceDTO();
        satRef.name                  = "auth";
        satRef.objectClass           = "com.acme.auth.AuthService";
        consumer.satisfiedReferences = List.of(satRef);

        // Sole provider -> DEACTIVATION
        final List<XImpactDTO> soleImpacts = ImpactAnalyzer.calculateDisableImpact(List.of(primaryProvider),
                List.of(primaryProvider, consumer), Collections.emptyList());
        assertEquals(1, soleImpacts.size());
        assertEquals("DEACTIVATION", soleImpacts.get(0).getImpactType());

        // Backup active provider present -> SERVICE_UNBIND instead of DEACTIVATION
        final var backupProvider = new XComponentDTO();
        backupProvider.id                = 3L;
        backupProvider.name              = "com.acme.auth.BackupAuth";
        backupProvider.state             = "ACTIVE";
        backupProvider.serviceInterfaces = List.of("com.acme.auth.AuthService");

        final List<XImpactDTO> failoverImpacts = ImpactAnalyzer.calculateDisableImpact(List.of(primaryProvider),
                List.of(primaryProvider, backupProvider, consumer), Collections.emptyList());
        assertEquals(1, failoverImpacts.size());
        assertEquals("SERVICE_UNBIND", failoverImpacts.get(0).getImpactType());
    }

    @Test
    public void testEnableImpactPredictsSatisfactionAndDynamicDependencyBinding() {
        final var enablingProvider = new XComponentDTO();
        enablingProvider.id                = 10L;
        enablingProvider.name              = "com.acme.metrics.Exporter";
        enablingProvider.state             = "DISABLED";
        enablingProvider.serviceInterfaces = List.of("com.acme.metrics.MetricsService");

        final var unsatisfiedComp = new XComponentDTO();
        unsatisfiedComp.id    = 11L;
        unsatisfiedComp.name  = "com.acme.metrics.Dashboard";
        unsatisfiedComp.state = "UNSATISFIED_REFERENCE";

        final var ref1 = new XReferenceDTO();
        ref1.name                  = "metrics";
        ref1.interfaceName         = "com.acme.metrics.MetricsService";
        ref1.cardinality           = "1..1";
        unsatisfiedComp.references = List.of(ref1);

        final var activeComp = new XComponentDTO();
        activeComp.id         = 12L;
        activeComp.name       = "com.acme.metrics.Registry";
        activeComp.state      = "ACTIVE";
        activeComp.references = List.of(ref1);

        final List<XImpactDTO> impacts = ImpactAnalyzer.calculateEnableImpact(List.of(enablingProvider),
                List.of(enablingProvider, unsatisfiedComp, activeComp), Collections.emptyList());

        assertEquals(2, impacts.size());
        assertTrue(impacts.stream().anyMatch(i -> "com.acme.metrics.Dashboard".equals(i.getAffectedItem())
                && "SATISFACTION".equals(i.getImpactType())));
        assertTrue(impacts.stream().anyMatch(i -> "com.acme.metrics.Registry".equals(i.getAffectedItem())
                && "DEPENDENCY".equals(i.getImpactType())));
    }
}
