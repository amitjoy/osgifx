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

public class BundleImpactAnalyzerStartTest {

    @Test
    public void testStartActivationCascadePredictsBundleActivationAndComponentSatisfaction() {
        final var startingBundle = new XBundleDTO();
        startingBundle.id               = 5L;
        startingBundle.symbolicName     = "com.acme.storage.impl";
        startingBundle.state            = "INSTALLED";
        startingBundle.exportedPackages = List.of(pkg("com.acme.storage"));

        final var waitingBundle = new XBundleDTO();
        waitingBundle.id               = 6L;
        waitingBundle.symbolicName     = "com.acme.reporting";
        waitingBundle.state            = "INSTALLED";
        waitingBundle.importedPackages = List.of(pkg("com.acme.storage"));

        final var hostedComp = new XComponentDTO();
        hostedComp.id                  = 100L;
        hostedComp.name                = "com.acme.storage.impl.StorageComponent";
        hostedComp.registeringBundleId = 5L;
        hostedComp.state               = "UNSATISFIED_CONFIGURATION";
        hostedComp.serviceInterfaces   = List.of("com.acme.storage.StorageService");

        final var unsatisfiedConsumerComp = new XComponentDTO();
        unsatisfiedConsumerComp.id                  = 101L;
        unsatisfiedConsumerComp.name                = "com.acme.reporting.ReportGenerator";
        unsatisfiedConsumerComp.registeringBundleId = 6L;
        unsatisfiedConsumerComp.state               = "UNSATISFIED_REFERENCE";

        final var refDef = new XReferenceDTO();
        refDef.name                        = "storage";
        refDef.interfaceName               = "com.acme.storage.StorageService";
        refDef.cardinality                 = "1..1";
        unsatisfiedConsumerComp.references = List.of(refDef);

        final List<XImpactDTO> impacts = ImpactAnalyzer.calculateStartImpact(List.of(startingBundle),
                List.of(startingBundle, waitingBundle), List.of(hostedComp, unsatisfiedConsumerComp));

        assertTrue(impacts.stream().anyMatch(
                i -> "com.acme.reporting".equals(i.getAffectedItem()) && "ACTIVATION".equals(i.getImpactType())));
        assertTrue(impacts.stream()
                .anyMatch(i -> "com.acme.storage.impl.StorageComponent".equals(i.getAffectedItem())
                        && "ACTIVATION".equals(i.getImpactType())));
        assertTrue(impacts.stream().anyMatch(i -> "com.acme.reporting.ReportGenerator".equals(i.getAffectedItem())
                && "SATISFACTION".equals(i.getImpactType())));
    }

    private static XPackageDTO pkg(final String name) {
        final var dto = new XPackageDTO();
        dto.name = name;
        return dto;
    }
}
