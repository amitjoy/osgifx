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
package com.osgifx.console.mcp.analyzer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.agent.dto.XPackageDTO;
import com.osgifx.console.agent.dto.XPackageType;
import com.osgifx.console.agent.dto.XReferenceDTO;
import com.osgifx.console.agent.dto.XSatisfiedReferenceDTO;
import com.osgifx.console.agent.dto.XServiceInfoDTO;

public class RuntimeImpactAnalyzerTest {

    @Test
    public void bundleBlastRadiusDetectsStaleWiringsServiceUnbindAndComponentDeactivation() {
        final XBundleDTO providerBundle = bundle(10L, "com.example.provider", "ACTIVE");
        providerBundle.exportedPackages   = List.of(pkg("com.example.api", "1.0.0", XPackageType.EXPORT));
        providerBundle.registeredServices = List.of(serviceInfo(100L, "com.example.api.DataService"));

        final XBundleDTO consumerBundle = bundle(20L, "com.example.consumer", "ACTIVE");
        consumerBundle.importedPackages = List.of(pkg("com.example.api", "1.0.0", XPackageType.IMPORT));
        consumerBundle.usedServices     = List.of(serviceInfo(100L, "com.example.api.DataService"));

        final XComponentDTO consumerComponent = component(
                1L, "com.example.consumer.DataComponent", 20L, "com.example.consumer", "ACTIVE");
        consumerComponent.references          = List.of(ref("data", "com.example.api.DataService", "1..1"));
        consumerComponent.satisfiedReferences = List.of(satisfiedRef("data", "com.example.api.DataService"));

        final var uninstallImpacts = RuntimeImpactAnalyzer.calculateBundleBlastRadius(
                "UNINSTALL", List.of(providerBundle), List.of(providerBundle, consumerBundle),
                List.of(consumerComponent));

        assertEquals(3, uninstallImpacts.size());
        assertTrue(uninstallImpacts.stream().anyMatch(
                i -> "com.example.consumer".equals(i.affectedItem) && "STALE_WIRING".equals(i.impactType)));
        assertTrue(uninstallImpacts.stream().anyMatch(
                i -> "com.example.consumer".equals(i.affectedItem) && "SERVICE_UNBIND".equals(i.impactType)));
        assertTrue(uninstallImpacts.stream().anyMatch(
                i -> "com.example.consumer.DataComponent".equals(i.affectedItem)
                        && "DEACTIVATION".equals(i.impactType)));
    }

    @Test
    public void bundleAndComponentActivationCascadesIdentifySatisfiedDownstreamComponents() {
        final XBundleDTO providerBundle = bundle(10L, "com.example.provider", "RESOLVED");
        providerBundle.exportedPackages = List.of(pkg("com.example.api", "1.0.0", XPackageType.EXPORT));

        final XBundleDTO waitingBundle = bundle(20L, "com.example.waiting", "RESOLVED");
        waitingBundle.importedPackages = List.of(pkg("com.example.api", "1.0.0", XPackageType.IMPORT));

        final XComponentDTO providerComp = component(
                1L, "com.example.provider.Impl", 10L, "com.example.provider", "UNSATISFIED_CONFIGURATION");
        providerComp.serviceInterfaces = List.of("com.example.api.DataService");

        final XComponentDTO waitingComp = component(
                2L, "com.example.waiting.Consumer", 20L, "com.example.waiting", "UNSATISFIED_REFERENCE");
        waitingComp.references = List.of(ref("data", "com.example.api.DataService", "1..1"));

        final var bundleCascade = RuntimeImpactAnalyzer.calculateBundleActivationCascade(
                List.of(providerBundle), List.of(providerBundle, waitingBundle), List.of(providerComp, waitingComp));

        assertTrue(bundleCascade.stream().anyMatch(
                i -> "com.example.waiting".equals(i.affectedItem) && "ACTIVATION".equals(i.impactType)));
        assertTrue(bundleCascade.stream().anyMatch(
                i -> "com.example.provider.Impl".equals(i.affectedItem) && "ACTIVATION".equals(i.impactType)));
        assertTrue(bundleCascade.stream().anyMatch(
                i -> "com.example.waiting.Consumer".equals(i.affectedItem) && "SATISFACTION".equals(i.impactType)));

        final var compCascade = RuntimeImpactAnalyzer.calculateComponentActivationCascade(
                List.of(providerComp), List.of(providerComp, waitingComp));
        assertEquals(1, compCascade.size());
        assertEquals("com.example.waiting.Consumer", compCascade.get(0).affectedItem);
        assertEquals("SATISFACTION", compCascade.get(0).impactType);
    }

    @Test
    public void componentBlastRadiusDistinguishesSingleProviderDeactivationFromFallbackUnbind() {
        final XComponentDTO provider1 = component(1L, "com.example.Provider1", 10L, "b1", "ACTIVE");
        provider1.serviceInterfaces = List.of("com.example.Api");

        final XComponentDTO provider2 = component(2L, "com.example.Provider2", 11L, "b2", "ACTIVE");
        provider2.serviceInterfaces = List.of("com.example.Api");

        final XComponentDTO consumer = component(3L, "com.example.Consumer", 20L, "b3", "ACTIVE");
        consumer.references          = List.of(ref("api", "com.example.Api", "1..1"));
        consumer.satisfiedReferences = List.of(satisfiedRef("api", "com.example.Api"));

        // With provider2 still active, disabling provider1 only causes SERVICE_UNBIND
        final var withFallback = RuntimeImpactAnalyzer.calculateComponentBlastRadius(
                List.of(provider1), List.of(provider1, provider2, consumer), List.of());
        assertEquals(1, withFallback.size());
        assertEquals("SERVICE_UNBIND", withFallback.get(0).impactType);

        // Without fallback provider, disabling provider1 causes DEACTIVATION
        final var noFallback = RuntimeImpactAnalyzer.calculateComponentBlastRadius(
                List.of(provider1), List.of(provider1, consumer), List.of());
        assertEquals(1, noFallback.size());
        assertEquals("DEACTIVATION", noFallback.get(0).impactType);
    }

    private static XBundleDTO bundle(final long id, final String bsn, final String state) {
        final var b = new XBundleDTO();
        b.id           = id;
        b.symbolicName = bsn;
        b.state        = state;
        return b;
    }

    private static XPackageDTO pkg(final String name, final String version, final XPackageType type) {
        final var p = new XPackageDTO();
        p.name    = name;
        p.version = version;
        p.type    = type;
        return p;
    }

    private static XServiceInfoDTO serviceInfo(final long id, final String objectClass) {
        final var s = new XServiceInfoDTO();
        s.id          = id;
        s.objectClass = objectClass;
        return s;
    }

    private static XComponentDTO component(final long id,
                                           final String name,
                                           final long bundleId,
                                           final String bsn,
                                           final String state) {
        final var c = new XComponentDTO();
        c.id                  = id;
        c.name                = name;
        c.registeringBundleId = bundleId;
        c.registeringBundle   = bsn;
        c.state               = state;
        return c;
    }

    private static XReferenceDTO ref(final String name, final String iface, final String cardinality) {
        final var r = new XReferenceDTO();
        r.name          = name;
        r.interfaceName = iface;
        r.cardinality   = cardinality;
        return r;
    }

    private static XSatisfiedReferenceDTO satisfiedRef(final String name, final String objectClass) {
        final var sr = new XSatisfiedReferenceDTO();
        sr.name        = name;
        sr.objectClass = objectClass;
        return sr;
    }
}
