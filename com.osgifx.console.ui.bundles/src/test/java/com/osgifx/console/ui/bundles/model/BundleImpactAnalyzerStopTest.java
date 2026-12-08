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
package com.osgifx.console.ui.bundles.model;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.agent.dto.XPackageDTO;
import com.osgifx.console.agent.dto.XReferenceDTO;
import com.osgifx.console.agent.dto.XSatisfiedReferenceDTO;
import com.osgifx.console.agent.dto.XServiceInfoDTO;

public class BundleImpactAnalyzerStopTest {

    @Test
    public void testStopAndUninstallBlastRadiusCoversWiringServiceUnbindAndScrDeactivation() {
        final var provider = new XBundleDTO();
        provider.id               = 1L;
        provider.symbolicName     = "com.acme.api.provider";
        provider.state            = "ACTIVE";
        provider.exportedPackages = List.of(pkg("com.acme.api"));

        final var svc = new XServiceInfoDTO();
        svc.id                      = 50L;
        svc.objectClass             = "com.acme.api.PaymentService";
        provider.registeredServices = List.of(svc);

        final var consumer = new XBundleDTO();
        consumer.id               = 2L;
        consumer.symbolicName     = "com.acme.web";
        consumer.state            = "ACTIVE";
        consumer.importedPackages = List.of(pkg("com.acme.api"));
        consumer.usedServices     = List.of(svc);

        final var comp = new XComponentDTO();
        comp.id                  = 10L;
        comp.name                = "com.acme.web.CheckoutComponent";
        comp.registeringBundle   = "com.acme.web";
        comp.registeringBundleId = 2L;
        comp.state               = "ACTIVE";

        final var refDef = new XReferenceDTO();
        refDef.name          = "payment";
        refDef.interfaceName = "com.acme.api.PaymentService";
        refDef.cardinality   = "1..1";
        comp.references      = List.of(refDef);

        final var satRef = new XSatisfiedReferenceDTO();
        satRef.name              = "payment";
        satRef.objectClass       = "com.acme.api.PaymentService";
        comp.satisfiedReferences = List.of(satRef);

        final List<XImpactDTO> stopImpacts = ImpactAnalyzer.calculateStopImpact("STOP", List.of(provider),
                List.of(provider, consumer), List.of(comp));

        assertTrue(stopImpacts.stream().anyMatch(
                i -> "com.acme.web".equals(i.getAffectedItem()) && "DEPENDENCY".equals(i.getImpactType())));
        assertTrue(stopImpacts.stream().anyMatch(
                i -> "com.acme.web".equals(i.getAffectedItem()) && "SERVICE_UNBIND".equals(i.getImpactType())));
        assertTrue(stopImpacts.stream().anyMatch(i -> "com.acme.web.CheckoutComponent".equals(i.getAffectedItem())
                && "DEACTIVATION".equals(i.getImpactType())));

        final List<XImpactDTO> uninstallImpacts = ImpactAnalyzer.calculateStopImpact("UNINSTALL", List.of(provider),
                List.of(provider, consumer), List.of(comp));
        assertTrue(uninstallImpacts.stream().anyMatch(
                i -> "com.acme.web".equals(i.getAffectedItem()) && "STALE_WIRING".equals(i.getImpactType())));
    }

    private static XPackageDTO pkg(final String name) {
        final var dto = new XPackageDTO();
        dto.name = name;
        return dto;
    }
}
