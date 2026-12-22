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

import static java.util.stream.Collectors.toSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.osgi.dto.DTO;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XComponentDTO;

/**
 * Pure DTO-based impact analyzer for simulating Blast Radius (bundle stop/uninstall
 * or DS component disable) and Activation Cascade (bundle start or DS component enable)
 * without requiring JavaFX UI dependencies.
 */
public final class RuntimeImpactAnalyzer {

    public static final class ImpactEntryDTO extends DTO {
        public String affectedItem;
        public String impactType;
        public String description;

        public ImpactEntryDTO() {
        }

        public ImpactEntryDTO(final String affectedItem, final String impactType, final String description) {
            this.affectedItem = affectedItem;
            this.impactType   = impactType;
            this.description  = description;
        }
    }

    private RuntimeImpactAnalyzer() {
        throw new IllegalAccessError("Cannot be instantiated");
    }

    public static Optional<XBundleDTO> findBundle(final String target, final Collection<XBundleDTO> allBundles) {
        if (target == null || target.isBlank() || allBundles == null) {
            return Optional.empty();
        }
        final String trimmed = target.strip();
        try {
            final long id = Long.parseLong(trimmed);
            final var  byId = allBundles.stream().filter(b -> b.id == id).findFirst();
            if (byId.isPresent()) {
                return byId;
            }
        } catch (final NumberFormatException _) {
            // match by symbolic name
        }
        return allBundles.stream().filter(b -> trimmed.equals(b.symbolicName)).findFirst();
    }

    public static List<XComponentDTO> findComponents(final String target,
                                                     final Collection<XComponentDTO> allComponents) {
        if (target == null || target.isBlank() || allComponents == null) {
            return List.of();
        }
        final String trimmed = target.strip();
        try {
            final long id   = Long.parseLong(trimmed);
            final var  byId = allComponents.stream().filter(c -> c.id == id).toList();
            if (!byId.isEmpty()) {
                return byId;
            }
        } catch (final NumberFormatException _) {
            // match by component name
        }
        return allComponents.stream().filter(c -> trimmed.equals(c.name)).toList();
    }

    public static List<ImpactEntryDTO> calculateBundleBlastRadius(final String action,
                                                                  final Collection<XBundleDTO> bundlesToStop,
                                                                  final Collection<XBundleDTO> allBundles,
                                                                  final Collection<XComponentDTO> allComponents) {
        if (bundlesToStop == null || bundlesToStop.isEmpty() || allBundles == null) {
            return List.of();
        }
        final List<ImpactEntryDTO>       impacts       = new ArrayList<>();
        final Map<Long, Set<XBundleDTO>> adjacency     = buildPackageConsumerAdjacency(allBundles);
        final Set<Long>                  stoppingIds   = bundlesToStop.stream().map(b -> b.id).collect(toSet());
        final Set<String>                stoppingBsns  = bundlesToStop.stream().map(b -> b.symbolicName)
                .collect(toSet());
        final Set<Long>                  wiredVisited  = new HashSet<>(stoppingIds);
        final Set<String>                serviceUnbind = new HashSet<>();
        final Set<String>                compVisited   = new HashSet<>();

        // 1. Transitive package wiring consumers (BFS)
        final Deque<XBundleDTO> queue = new ArrayDeque<>(bundlesToStop);
        while (!queue.isEmpty()) {
            final XBundleDTO current = queue.poll();
            for (final XBundleDTO consumer : adjacency.getOrDefault(current.id, Set.of())) {
                if (wiredVisited.add(consumer.id)) {
                    if ("UNINSTALL".equalsIgnoreCase(action)) {
                        impacts.add(new ImpactEntryDTO(consumer.symbolicName, "STALE_WIRING",
                                                       "Wirings will remain 'stale' after uninstallation until a Package Refresh is performed."));
                    } else {
                        impacts.add(new ImpactEntryDTO(consumer.symbolicName, "DEPENDENCY",
                                                       "Static wiring persists in memory even after the provider bundle is stopped."));
                    }
                    queue.add(consumer);
                }
            }
        }

        // 2. Direct OSGi service & DS component dependencies
        for (final XBundleDTO bundle : bundlesToStop) {
            if (bundle.registeredServices == null || bundle.registeredServices.isEmpty()) {
                continue;
            }
            final Set<Long>   serviceIds        = bundle.registeredServices.stream().map(s -> s.id).collect(toSet());
            final Set<String> serviceInterfaces = bundle.registeredServices.stream().map(s -> s.objectClass)
                    .collect(toSet());

            for (final XBundleDTO consumer : allBundles) {
                if (stoppingIds.contains(consumer.id) || consumer.usedServices == null
                        || serviceUnbind.contains(consumer.symbolicName)) {
                    continue;
                }
                final boolean usesService = consumer.usedServices.stream().anyMatch(s -> serviceIds.contains(s.id));
                if (usesService) {
                    serviceUnbind.add(consumer.symbolicName);
                    impacts.add(new ImpactEntryDTO(consumer.symbolicName, "SERVICE_UNBIND",
                                                   "Service consumers will be unbound immediately upon stopping the target."));
                }
            }

            if (allComponents != null) {
                for (final XComponentDTO component : allComponents) {
                    if (stoppingIds.contains(component.registeringBundleId) || compVisited.contains(component.name)
                            || component.satisfiedReferences == null) {
                        continue;
                    }
                    for (final var ref : component.satisfiedReferences) {
                        if (!matchesAny(ref.objectClass, serviceInterfaces) || component.references == null) {
                            continue;
                        }
                        final var refDef = component.references.stream().filter(r -> r.name.equals(ref.name))
                                .findFirst();
                        if (refDef.isEmpty()) {
                            continue;
                        }
                        final boolean isMandatory = refDef.get().cardinality != null
                                && refDef.get().cardinality.startsWith("1");
                        if (isMandatory) {
                            final long otherCompProviders = allComponents.stream()
                                    .filter(c -> !compVisited.contains(c.name))
                                    .filter(c -> !stoppingBsns.contains(c.registeringBundle))
                                    .filter(c -> "SATISFIED".equals(c.state) || "ACTIVE".equals(c.state))
                                    .filter(c -> c.serviceInterfaces != null
                                            && matchesAny(ref.objectClass, c.serviceInterfaces))
                                    .count();

                            final long otherBundleProviders = allBundles.stream()
                                    .filter(b -> !stoppingBsns.contains(b.symbolicName))
                                    .filter(b -> b.registeredServices != null)
                                    .filter(b -> b.registeredServices.stream()
                                            .anyMatch(s -> isMatch(ref.objectClass, s.objectClass)))
                                    .count();

                            if (otherCompProviders + otherBundleProviders == 0) {
                                impacts.add(new ImpactEntryDTO(component.name, "DEACTIVATION",
                                                               "Mandatory service reference '" + ref.name
                                                                       + "' will be unsatisfied, leading to component deactivation."));
                            } else {
                                impacts.add(new ImpactEntryDTO(component.name, "SERVICE_UNBIND",
                                                               "One of the providers for mandatory service reference '"
                                                                       + ref.name + "' will be gone."));
                            }
                        } else {
                            impacts.add(new ImpactEntryDTO(component.name, "SERVICE_UNBIND",
                                                           "Optional service reference '" + ref.name
                                                                   + "' will be unbound."));
                        }
                        compVisited.add(component.name);
                        break;
                    }
                }
            }
        }
        return impacts;
    }

    public static List<ImpactEntryDTO> calculateBundleActivationCascade(final Collection<XBundleDTO> bundlesToStart,
                                                                        final Collection<XBundleDTO> allBundles,
                                                                        final Collection<XComponentDTO> allComponents) {
        if (bundlesToStart == null || bundlesToStart.isEmpty() || allBundles == null) {
            return List.of();
        }
        final List<ImpactEntryDTO>       impacts      = new ArrayList<>();
        final Map<Long, Set<XBundleDTO>> adjacency    = buildPackageConsumerAdjacency(allBundles);
        final Set<Long>                  toStartIds   = bundlesToStart.stream().map(b -> b.id).collect(toSet());
        final Set<String>                addedBundles = bundlesToStart.stream().map(b -> b.symbolicName)
                .collect(toSet());
        final Set<String>                addedComps   = new HashSet<>();

        // 1. Transitive package wiring consumers (BFS)
        final Deque<XBundleDTO> queue   = new ArrayDeque<>(bundlesToStart);
        final Set<Long>         visited = new HashSet<>(toStartIds);
        while (!queue.isEmpty()) {
            final XBundleDTO current = queue.poll();
            for (final XBundleDTO affected : adjacency.getOrDefault(current.id, Set.of())) {
                if (visited.add(affected.id) && addedBundles.add(affected.symbolicName)) {
                    final boolean isNotActive = !"ACTIVE".equalsIgnoreCase(affected.state)
                            && !"STARTING".equalsIgnoreCase(affected.state);
                    if (isNotActive) {
                        impacts.add(new ImpactEntryDTO(affected.symbolicName, "ACTIVATION",
                                                       "Permits activation once dependencies are available."));
                    } else {
                        impacts.add(new ImpactEntryDTO(affected.symbolicName, "DEPENDENCY",
                                                       "Static wiring to this provider is already established."));
                    }
                    queue.add(affected);
                }
            }
        }

        // 2. Hosted & downstream DS components
        if (allComponents != null) {
            final Set<String> servicesToBeRegistered = new HashSet<>();
            allComponents.stream().filter(c -> toStartIds.contains(c.registeringBundleId))
                    .filter(c -> c.serviceInterfaces != null).flatMap(c -> c.serviceInterfaces.stream())
                    .forEach(servicesToBeRegistered::add);

            bundlesToStart.stream().filter(b -> b.registeredServices != null)
                    .flatMap(b -> b.registeredServices.stream()).map(s -> s.objectClass)
                    .forEach(servicesToBeRegistered::add);

            for (final XComponentDTO component : allComponents) {
                if (addedComps.contains(component.name)) {
                    continue;
                }
                if (toStartIds.contains(component.registeringBundleId)) {
                    impacts.add(new ImpactEntryDTO(component.name, "ACTIVATION",
                                                   "Component will be activated as its hosting bundle is starting."));
                    addedComps.add(component.name);
                    continue;
                }
                if (component.references == null) {
                    continue;
                }
                final boolean isAffected = component.references.stream().anyMatch(
                        refDef -> refDef.interfaceName != null
                                && matchesAny(refDef.interfaceName, servicesToBeRegistered));
                if (isAffected) {
                    final boolean isNotActive = !"ACTIVE".equalsIgnoreCase(component.state)
                            && !"SATISFIED".equalsIgnoreCase(component.state);
                    if (isNotActive) {
                        impacts.add(new ImpactEntryDTO(component.name, "SATISFACTION",
                                                       "New service availability may satisfy this component's references."));
                    } else {
                        impacts.add(new ImpactEntryDTO(component.name, "DEPENDENCY",
                                                       "Component will bind to additional service providers once available."));
                    }
                    addedComps.add(component.name);
                }
            }
        }
        return impacts;
    }

    public static List<ImpactEntryDTO> calculateComponentBlastRadius(final Collection<XComponentDTO> componentsToDisable,
                                                                     final Collection<XComponentDTO> allComponents,
                                                                     final Collection<XBundleDTO> allBundles) {
        if (componentsToDisable == null || componentsToDisable.isEmpty() || allComponents == null) {
            return List.of();
        }
        final List<ImpactEntryDTO> impacts          = new ArrayList<>();
        final Set<Long>            toDisableIds     = componentsToDisable.stream().map(c -> c.id).collect(toSet());
        final Set<String>          alreadyAdded     = new HashSet<>();
        final Set<String>          targetInterfaces = componentsToDisable.stream()
                .filter(c -> c.serviceInterfaces != null).flatMap(c -> c.serviceInterfaces.stream()).collect(toSet());

        for (final XComponentDTO component : allComponents) {
            if (toDisableIds.contains(component.id) || alreadyAdded.contains(component.name)
                    || component.satisfiedReferences == null || component.references == null) {
                continue;
            }
            for (final var ref : component.satisfiedReferences) {
                if (!matchesAny(ref.objectClass, targetInterfaces)) {
                    continue;
                }
                final var refDef = component.references.stream().filter(r -> r.name.equals(ref.name)).findFirst();
                if (refDef.isEmpty()) {
                    continue;
                }
                final boolean isMandatory = refDef.get().cardinality != null
                        && refDef.get().cardinality.startsWith("1");
                if (isMandatory) {
                    final long otherCompProviders = allComponents.stream()
                            .filter(c -> !alreadyAdded.contains(c.name))
                            .filter(c -> !toDisableIds.contains(c.id))
                            .filter(c -> "SATISFIED".equals(c.state) || "ACTIVE".equals(c.state))
                            .filter(c -> c.serviceInterfaces != null
                                    && matchesAny(ref.objectClass, c.serviceInterfaces))
                            .count();

                    final long otherBundleProviders = allBundles == null ? 0
                            : allBundles.stream().filter(b -> b.registeredServices != null)
                                    .filter(b -> b.registeredServices.stream()
                                            .anyMatch(s -> isMatch(ref.objectClass, s.objectClass)))
                                    .count();

                    if (otherCompProviders + otherBundleProviders == 0) {
                        impacts.add(new ImpactEntryDTO(component.name, "DEACTIVATION",
                                                       "Mandatory service reference '" + ref.name
                                                               + "' will be unsatisfied, leading to component deactivation."));
                    } else {
                        impacts.add(new ImpactEntryDTO(component.name, "SERVICE_UNBIND",
                                                       "One of the providers for mandatory service reference '"
                                                               + ref.name + "' will be gone."));
                    }
                } else {
                    impacts.add(new ImpactEntryDTO(component.name, "SERVICE_UNBIND",
                                                   "Optional service reference '" + ref.name + "' will be unbound."));
                }
                alreadyAdded.add(component.name);
                break;
            }
        }
        return impacts;
    }

    public static List<ImpactEntryDTO> calculateComponentActivationCascade(final Collection<XComponentDTO> componentsToEnable,
                                                                           final Collection<XComponentDTO> allComponents) {
        if (componentsToEnable == null || componentsToEnable.isEmpty() || allComponents == null) {
            return List.of();
        }
        final List<ImpactEntryDTO> impacts          = new ArrayList<>();
        final Set<Long>            toEnableIds      = componentsToEnable.stream().map(c -> c.id).collect(toSet());
        final Set<String>          alreadyAdded     = new HashSet<>();
        final Set<String>          targetInterfaces = componentsToEnable.stream()
                .filter(c -> c.serviceInterfaces != null).flatMap(c -> c.serviceInterfaces.stream()).collect(toSet());

        for (final XComponentDTO component : allComponents) {
            if (toEnableIds.contains(component.id) || alreadyAdded.contains(component.name)
                    || component.references == null) {
                continue;
            }
            final boolean isAffected = component.references.stream()
                    .anyMatch(refDef -> refDef.interfaceName != null
                            && matchesAny(refDef.interfaceName, targetInterfaces));
            if (isAffected) {
                final boolean isNotActive = !"ACTIVE".equalsIgnoreCase(component.state)
                        && !"SATISFIED".equalsIgnoreCase(component.state);
                if (isNotActive) {
                    impacts.add(new ImpactEntryDTO(component.name, "SATISFACTION",
                                                   "New service availability may satisfy this component's references."));
                } else {
                    impacts.add(new ImpactEntryDTO(component.name, "DEPENDENCY",
                                                   "Component will bind to additional service providers once available."));
                }
                alreadyAdded.add(component.name);
            }
        }
        return impacts;
    }

    private static Map<Long, Set<XBundleDTO>> buildPackageConsumerAdjacency(final Collection<XBundleDTO> allBundles) {
        final Map<Long, Set<XBundleDTO>> adjacency = new HashMap<>();
        for (final XBundleDTO consumer : allBundles) {
            if (consumer.importedPackages == null || consumer.importedPackages.isEmpty()) {
                continue;
            }
            final Set<String> importedNames = consumer.importedPackages.stream().map(p -> p.name).collect(toSet());
            for (final XBundleDTO provider : allBundles) {
                if (provider.id == consumer.id || provider.exportedPackages == null) {
                    continue;
                }
                final boolean providesPackage = provider.exportedPackages.stream()
                        .anyMatch(p -> importedNames.contains(p.name));
                if (providesPackage) {
                    adjacency.computeIfAbsent(provider.id, _ -> new LinkedHashSet<>()).add(consumer);
                }
            }
        }
        return Collections.unmodifiableMap(adjacency);
    }

    private static boolean isMatch(final String interface1, final String interface2) {
        if (interface1 == null || interface2 == null) {
            return false;
        }
        for (final String p1 : interface1.split(",")) {
            for (final String p2 : interface2.split(",")) {
                if (p1.trim().equals(p2.trim())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesAny(final String target, final Collection<String> interfaces) {
        return target != null && interfaces != null && interfaces.stream().anyMatch(i -> isMatch(target, i));
    }
}
