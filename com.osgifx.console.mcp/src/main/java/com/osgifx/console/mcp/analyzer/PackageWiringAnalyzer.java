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

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XPackageDTO;

/**
 * Aggregates exported and imported Java packages across OSGi bundles and detects
 * split/duplicate package exports.
 */
public final class PackageWiringAnalyzer {

    private PackageWiringAnalyzer() {
        throw new IllegalAccessError("Cannot be instantiated");
    }

    public static List<Map<String, Object>> summarizePackages(final Collection<XBundleDTO> bundles,
                                                              final boolean duplicatesOnly,
                                                              final String exactPackageName) {
        if (bundles == null || bundles.isEmpty()) {
            return Collections.emptyList();
        }

        final Map<String, PackageWiringSummary> summaryMap = new LinkedHashMap<>();
        for (final XBundleDTO bundle : bundles) {
            final String bundleLabel = bundle.symbolicName + " [" + bundle.id + "]";
            if (bundle.exportedPackages != null) {
                for (final XPackageDTO pkg : bundle.exportedPackages) {
                    if (exactPackageName != null && !exactPackageName.equals(pkg.name)) {
                        continue;
                    }
                    final String key = pkg.name + ":" + pkg.version;
                    summaryMap.computeIfAbsent(key, _ -> new PackageWiringSummary(pkg.name, pkg.version))
                            .exporters.add(bundleLabel);
                }
            }
            if (bundle.importedPackages != null) {
                for (final XPackageDTO pkg : bundle.importedPackages) {
                    if (exactPackageName != null && !exactPackageName.equals(pkg.name)) {
                        continue;
                    }
                    final String key = pkg.name + ":" + pkg.version;
                    summaryMap.computeIfAbsent(key, _ -> new PackageWiringSummary(pkg.name, pkg.version))
                            .importers.add(bundleLabel);
                }
            }
        }

        final List<Map<String, Object>> result = new ArrayList<>();
        for (final PackageWiringSummary item : summaryMap.values()) {
            final boolean isDuplicate = item.exporters.size() > 1;
            if (duplicatesOnly && !isDuplicate) {
                continue;
            }
            final Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", item.name);
            map.put("version", item.version);
            map.put("isDuplicateExport", isDuplicate);
            map.put("exporters", new ArrayList<>(item.exporters));
            map.put("importers", new ArrayList<>(item.importers));
            result.add(map);
        }
        return result;
    }

    private static final class PackageWiringSummary {
        final String      name;
        final String      version;
        final Set<String> exporters = new LinkedHashSet<>();
        final Set<String> importers = new LinkedHashSet<>();

        PackageWiringSummary(final String name, final String version) {
            this.name    = name;
            this.version = version;
        }
    }
}
