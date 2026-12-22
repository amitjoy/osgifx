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
package com.osgifx.console.mcp.provider;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicy.DYNAMIC;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.osgi.framework.BundleContext;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.XRemoteServiceDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;
import com.osgifx.console.mcp.analyzer.PackageWiringAnalyzer;
import com.osgifx.console.mcp.server.McpJsonRpcServer;
import com.osgifx.console.mcp.server.McpJsonRpcServer.PromptArgument;
import com.osgifx.console.mcp.server.McpJsonRpcServer.PromptMessage;
import com.osgifx.console.mcp.server.McpJsonRpcServer.ResourceNotFoundException;
import com.osgifx.console.supervisor.Supervisor;

/**
 * Registers built-in read-only {@code osgifx://} MCP resources, URI templates,
 * and curated OSGi diagnostic prompts on the embedded {@link McpJsonRpcServer}.
 */
@Component(immediate = true)
public class McpBuiltinContentRegistrar {

    private static final String JSON_MIME            = "application/json";
    private static final int    DEFAULT_LOG_SNAPSHOT = 200;
    private static final int    LOG_HEADER_BYTES     = 28;
    private static final String BUNDLE_URI_PREFIX    = "osgifx://bundles/";
    private static final String PACKAGE_URI_PREFIX   = "osgifx://packages/";
    private static final String COMPONENT_URI_PREFIX = "osgifx://components/";
    private static final String SERVICE_URI_PREFIX   = "osgifx://services/";
    private static final String CONFIG_URI_PREFIX    = "osgifx://configurations/";
    private static final String CONDITION_URI_PREFIX = "osgifx://conditions/";
    private static final String PROPERTY_URI_PREFIX  = "osgifx://properties/";

    @Reference(cardinality = MANDATORY, policy = STATIC)
    private McpServerProvider mcpProvider;

    @Reference(cardinality = OPTIONAL, policy = DYNAMIC, policyOption = GREEDY)
    private volatile Supervisor supervisor;

    private SnapshotDecoder decoder;

    @Activate
    void activate(final BundleContext context) {
        decoder = new SnapshotDecoder(context == null ? new BinaryCodec() : new BinaryCodec(context));
        final McpJsonRpcServer server = mcpProvider.getServer();
        registerResources(server);
        registerResourceTemplates(server);
        registerPrompts(server);
    }

    @Deactivate
    void deactivate() {
        final McpJsonRpcServer server = mcpProvider.getServer();
        server.clearResources();
        server.clearPrompts();
    }

    private void registerResources(final McpJsonRpcServer server) {
        server.registerResource("osgifx://bundles", "OSGi Bundles",
                "Read-only snapshot of all installed OSGi bundles (ID, symbolic name, version, state, wirings, and services).",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllBundles();
                });

        server.registerResource("osgifx://packages", "OSGi Exported & Imported Packages",
                "Read-only snapshot of all exported and imported Java packages across bundles, including exporter/importer lists and duplicate-export flags.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList()
                            : PackageWiringAnalyzer.summarizePackages(agent.getAllBundles(), false, null);
                });

        server.registerResource("osgifx://components", "Declarative Services Components",
                "Read-only snapshot of all SCR Declarative Services components and their reference satisfaction states.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllComponents();
                });

        server.registerResource("osgifx://services", "OSGi Service Registry",
                "Read-only snapshot of all services currently registered in the OSGi Service Registry.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllServices();
                });

        server.registerResource("osgifx://configurations", "Configuration Admin PIDs",
                "Read-only snapshot of all OSGi Configuration Admin PIDs, properties, and metatype descriptors.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllConfigurations();
                });

        server.registerResource("osgifx://conditions", "OSGi R8 Conditions",
                "Read-only snapshot of all OSGi R8 Conditions (ACTIVE, MISSING, MOCKED) and dependent DS components.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllConditions();
                });

        server.registerResource("osgifx://properties", "Framework & System Properties",
                "Read-only snapshot of all OSGi Framework and JVM System properties.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllProperties();
                });

        server.registerResource("osgifx://threads", "JVM Threads",
                "Read-only snapshot of live JVM threads, thread states, priorities, and deadlock flags.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllThreads();
                });

        server.registerResource("osgifx://http", "HTTP Whiteboard Components",
                "Read-only snapshot of registered HTTP servlets, resources, filters, listeners, and error pages.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getHttpComponents();
                });

        server.registerResource("osgifx://jaxrs", "JAX-RS Whiteboard Components",
                "Read-only snapshot of registered OSGi JAX-RS Whiteboard applications, resources, extensions, and failed components.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getJaxRsComponents();
                });

        server.registerResource("osgifx://cdi", "OSGi CDI Containers",
                "Read-only snapshot of OSGi CDI containers, components, extensions, and configurations.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getCdiContainers();
                });

        server.registerResource("osgifx://rsa", "Remote Service Admin Endpoints",
                "Read-only snapshot of imported and exported OSGi Remote Service Admin (RSA) endpoints.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        return Collections.emptyList();
                    }
                    final byte[] raw = agent.remoteServices();
                    return raw == null || raw.length == 0 ? Collections.emptyList()
                            : decoder.decodeList(raw, XRemoteServiceDTO.class);
                });

        server.registerResource("osgifx://healthchecks", "Felix Health Checks",
                "Read-only metadata snapshot of registered Apache Felix Health Checks (does not execute them).",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllHealthChecks();
                });

        server.registerResource("osgifx://loggers", "Bundle Logger Contexts",
                "Read-only snapshot of OSGi R7 Bundle Logger Contexts and effective log levels.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getBundleLoggerContexts();
                });

        server.registerResource("osgifx://roles", "UserAdmin Roles",
                "Read-only snapshot of configured OSGi UserAdmin users, groups, and properties.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getAllRoles();
                });

        server.registerResource("osgifx://memory", "JVM Memory & Heap Usage",
                "Read-only summary of JVM memory statistics, heap/non-heap usage, and memory pools.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        return Collections.emptyMap();
                    }
                    final Map<String, Object> summary = new LinkedHashMap<>();
                    summary.put("memoryInfo", agent.getMemoryInfo());
                    summary.put("heapUsage", agent.getHeapUsage());
                    return summary;
                });

        server.registerResource("osgifx://capabilities", "OSGi Runtime Capabilities",
                "Availability summary of optional OSGi compendium specifications wired on the connected runtime.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    return agent == null ? Collections.emptyList() : agent.getRuntimeCapabilities();
                });

        server.registerResource("osgifx://logs", "OSGi Runtime Logs",
                "Recent OSGi LogService entries decoded from the agent's flight-recorder ring buffer.",
                JSON_MIME, () -> {
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        return Collections.emptyList();
                    }
                    return decodeBinaryLogSnapshot(agent.getLogSnapshot(DEFAULT_LOG_SNAPSHOT));
                });
    }

    private void registerResourceTemplates(final McpJsonRpcServer server) {
        server.registerResourceTemplate("osgifx://bundles/{bundleId}", "OSGi Bundle Details",
                "Detailed bundle descriptor and wiring revisions for a specific numeric bundleId.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(BUNDLE_URI_PREFIX)) {
                        return null;
                    }
                    final String rawId = uri.substring(BUNDLE_URI_PREFIX.length()).strip();
                    final long   bundleId;
                    try {
                        bundleId = Long.parseLong(rawId);
                    } catch (final NumberFormatException _) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var bundles = agent.getAllBundles();
                    final var bundle  = bundles == null ? null
                            : bundles.stream().filter(b -> b.id == bundleId).findFirst().orElse(null);
                    if (bundle == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    try {
                        final Map<String, Object> details = new LinkedHashMap<>();
                        details.put("bundle", bundle);
                        details.put("revisions", agent.getBundleRevisons(bundleId));
                        return details;
                    } catch (final Exception e) {
                        throw new RuntimeException(e);
                    }
                });

        server.registerResourceTemplate("osgifx://packages/{packageName}", "OSGi Package Wiring Details",
                "Exported versions, duplicate-export status, and exporter/importer bundles for a specific Java package name.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(PACKAGE_URI_PREFIX)) {
                        return null;
                    }
                    final String pkgName = URLDecoder.decode(uri.substring(PACKAGE_URI_PREFIX.length()).strip(), UTF_8);
                    if (pkgName.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var matches = PackageWiringAnalyzer.summarizePackages(agent.getAllBundles(), false, pkgName);
                    if (matches.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    return matches;
                });

        server.registerResourceTemplate("osgifx://components/{name}", "DS Component Details",
                "Detailed Declarative Services component configurations matching the given component name.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(COMPONENT_URI_PREFIX)) {
                        return null;
                    }
                    final String componentName = URLDecoder.decode(
                            uri.substring(COMPONENT_URI_PREFIX.length()).strip(), UTF_8);
                    if (componentName.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var components = agent.getAllComponents();
                    final var matches    = components == null ? List.of()
                            : components.stream().filter(c -> componentName.equals(c.name)).toList();
                    if (matches.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    return matches;
                });

        server.registerResourceTemplate("osgifx://services/{serviceId}", "OSGi Service Details",
                "Detailed OSGi service descriptor, properties, registering bundle, and consumer bundles for a numeric serviceId.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(SERVICE_URI_PREFIX)) {
                        return null;
                    }
                    final String rawId = uri.substring(SERVICE_URI_PREFIX.length()).strip();
                    final long   serviceId;
                    try {
                        serviceId = Long.parseLong(rawId);
                    } catch (final NumberFormatException _) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var services = agent.getAllServices();
                    final var match    = services == null ? null
                            : services.stream().filter(s -> s.id == serviceId).findFirst().orElse(null);
                    if (match == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    return match;
                });

        server.registerResourceTemplate("osgifx://configurations/{pid}", "OSGi Configuration Details",
                "Configuration Admin properties and metatype descriptor matching an exact PID or all instances of a factory PID.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(CONFIG_URI_PREFIX)) {
                        return null;
                    }
                    final String targetPid = URLDecoder.decode(
                            uri.substring(CONFIG_URI_PREFIX.length()).strip(), UTF_8);
                    if (targetPid.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var configs = agent.getAllConfigurations();
                    if (configs == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var exact = configs.stream().filter(c -> targetPid.equals(c.pid)).findFirst();
                    if (exact.isPresent()) {
                        return exact.get();
                    }
                    final var factoryMatches = configs.stream().filter(c -> targetPid.equals(c.factoryPid)).toList();
                    if (!factoryMatches.isEmpty()) {
                        return factoryMatches;
                    }
                    throw new ResourceNotFoundException(uri);
                });

        server.registerResourceTemplate("osgifx://conditions/{identifier}", "OSGi R8 Condition Details",
                "OSGi R8 Condition state, properties, and satisfied/unsatisfied DS components for a condition ID or filter.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(CONDITION_URI_PREFIX)) {
                        return null;
                    }
                    final String rawId = URLDecoder.decode(
                            uri.substring(CONDITION_URI_PREFIX.length()).strip(), UTF_8);
                    if (rawId.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final String normalizedFilter = rawId.startsWith("(") ? rawId
                            : "(osgi.condition.id=" + rawId + ")";
                    final Agent  agent            = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var conditions = agent.getAllConditions();
                    final var match      = conditions == null ? null
                            : conditions.stream()
                                    .filter(c -> rawId.equals(c.identifier) || normalizedFilter.equals(c.identifier))
                                    .findFirst().orElse(null);
                    if (match == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    return match;
                });

        server.registerResourceTemplate("osgifx://properties/{name}", "OSGi Property Details",
                "Single OSGi Framework or JVM System property (value and source type) matching the given property name.",
                JSON_MIME, uri -> {
                    if (!uri.startsWith(PROPERTY_URI_PREFIX)) {
                        return null;
                    }
                    final String propName = URLDecoder.decode(
                            uri.substring(PROPERTY_URI_PREFIX.length()).strip(), UTF_8);
                    if (propName.isEmpty()) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final Agent agent = currentAgent();
                    if (agent == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    final var props = agent.getAllProperties();
                    final var match = props == null ? null
                            : props.stream().filter(p -> propName.equals(p.name)).findFirst().orElse(null);
                    if (match == null) {
                        throw new ResourceNotFoundException(uri);
                    }
                    return match;
                });
    }

    private static void registerPrompts(final McpJsonRpcServer server) {
        server.registerPrompt(
                "diagnose_unsatisfied_components",
                "Guided root-cause workflow for diagnosing unsatisfied Declarative Services (DS) components.",
                List.of(new PromptArgument("componentName",
                        "Optional DS component name to focus the investigation on", false)),
                args -> {
                    final String target = args.get("componentName");
                    final String scope  = (target == null || target.isBlank())
                            ? "all non-ACTIVE/unsatisfied Declarative Services components"
                            : "the Declarative Services component '" + target + "'";
                    final String text = "Diagnose " + scope + " on the connected OSGi runtime:\n"
                            + "1. Read `osgifx://components` (or call `list_components` / `get_component_details`) to identify unsatisfied references, missing configuration PIDs, or activation failure stack traces.\n"
                            + "2. Check `osgifx://conditions` (`list_conditions`) for any `MISSING` OSGi R8 satisfying conditions blocking activation.\n"
                            + "3. If a mandatory service reference is unsatisfied, inspect `list_services` and `list_bundles` to determine whether the provider bundle is RESOLVED/INSTALLED or disabled.\n"
                            + "4. Summarize the exact root cause chain and propose the minimal safe remediation (asking for confirmation before mutating runtime state).";
                    return List.of(PromptMessage.userText(text));
                });

        server.registerPrompt(
                "assess_change_impact",
                "Pre-flight safety simulation before stopping/uninstalling a bundle or disabling/enabling a DS component.",
                List.of(
                        new PromptArgument("targetType", "Target kind: 'bundle' or 'component'", true),
                        new PromptArgument("target", "Bundle ID/BSN or DS component name/ID", true),
                        new PromptArgument("action", "Optional lifecycle action: STOP, UNINSTALL, START, DISABLE, or ENABLE", false)),
                args -> {
                    final String targetType = args.get("targetType");
                    final String target     = args.get("target");
                    final String action     = args.getOrDefault("action", "STOP");
                    final String text       = String.format(
                            "Perform a pre-flight impact assessment on %s '%s' (intended action: %s):\n"
                                    + "1. For stopping/uninstalling/disabling actions, run `analyze_blast_radius` with targetType='%s' and target='%s'.\n"
                                    + "2. For starting/enabling actions, run `analyze_activation_cascade` with targetType='%s' and target='%s'.\n"
                                    + "3. Group affected items by severity (`DEACTIVATION` > `STALE_WIRING` > `SERVICE_UNBIND` > `SATISFACTION` > `DEPENDENCY`), highlight any single-provider mandatory services without fallbacks, and recommend whether it is safe to proceed.",
                            targetType, target, action, targetType, target, targetType, target);
                    return List.of(PromptMessage.userText(text));
                });

        server.registerPrompt(
                "runtime_health_triage",
                "Comprehensive health triage of the connected OSGi framework.",
                List.of(new PromptArgument("focusArea",
                        "Optional focus area (e.g. 'wiring', 'http', 'jaxrs', 'cdi', 'logs')", false)),
                args -> {
                    final String focus = args.get("focusArea");
                    final String extra = (focus == null || focus.isBlank()) ? ""
                            : "\nPay special attention to focus area: " + focus + ".";
                    final String text = "Perform a comprehensive OSGi runtime health triage:\n"
                            + "1. Check `get_runtime_capabilities` (`osgifx://capabilities`) to see which compendium specs are active.\n"
                            + "2. Inspect `osgifx://bundles` for INSTALLED/RESOLVED non-fragment bundles and run `list_packages` with `duplicatesOnly=true` to check for split/duplicate package exports.\n"
                            + "3. Inspect `osgifx://components` and `osgifx://conditions` for unsatisfied components or missing R8 conditions.\n"
                            + "4. If Felix Health Checks are available, call `list_health_checks` / `run_health_checks`.\n"
                            + "5. Read `osgifx://logs` for recent ERROR/WARN entries and summarize actionable findings by severity."
                            + extra;
                    return List.of(PromptMessage.userText(text));
                });

        server.registerPrompt(
                "investigate_memory_and_leaks",
                "Guided JVM memory, thread contention, and bundle classloader leak investigation.",
                List.of(),
                _ -> List.of(PromptMessage.userText(
                        "Investigate memory pressure, thread contention, and classloader leaks on the connected OSGi runtime:\n"
                                + "1. Call `get_heap_usage`, `check_memory_usage`, and `estimate_diagnostic_sizes` to establish baseline heap/non-heap utilization.\n"
                                + "2. Call `list_threads` (and `capture_thread_dump` if deadlocked or blocked threads are detected) to inspect thread contention.\n"
                                + "3. Call `analyze_classloader_leaks` to detect stale bundle classloaders retained after bundle updates/uninstalls.\n"
                                + "4. Provide a concise diagnosis and, if a heap dump is warranted on a constrained link, recommend `capture_heap_dump` with a remote `outputPath`.")));
    }

    static List<Map<String, Object>> decodeBinaryLogSnapshot(final byte[] raw) {
        if (raw == null || raw.length < LOG_HEADER_BYTES) {
            return Collections.emptyList();
        }
        final List<Map<String, Object>> entries = new ArrayList<>();
        try (var dis = new DataInputStream(new ByteArrayInputStream(raw))) {
            while (dis.available() >= LOG_HEADER_BYTES) {
                final long timestamp = dis.readLong();
                final long bundleId  = dis.readLong();
                final int  level     = dis.readInt();
                final int  msgLen    = dis.readInt();
                final int  excLen    = dis.readInt();

                if (msgLen < 0 || excLen < 0 || msgLen + excLen > dis.available()) {
                    break;
                }
                final byte[] msgBytes = dis.readNBytes(msgLen);
                final byte[] excBytes = dis.readNBytes(excLen);

                final Map<String, Object> item = new LinkedHashMap<>();
                item.put("timestamp", timestamp);
                item.put("bundleId", bundleId);
                item.put("level", toLogLevelName(level));
                item.put("message", new String(msgBytes, UTF_8));
                if (excLen > 0) {
                    item.put("exception", new String(excBytes, UTF_8));
                }
                entries.add(item);
            }
        } catch (final Exception _) {
            // return entries decoded prior to truncated boundary
        }
        return entries;
    }

    private static String toLogLevelName(final int level) {
        return switch (level) {
            case 0 -> "AUDIT";
            case 1 -> "ERROR";
            case 2 -> "WARN";
            case 3 -> "INFO";
            case 4 -> "DEBUG";
            case 5 -> "TRACE";
            default -> "LEVEL_" + level;
        };
    }

    private Agent currentAgent() {
        final var sup = supervisor;
        return sup == null ? null : sup.getAgent();
    }
}
