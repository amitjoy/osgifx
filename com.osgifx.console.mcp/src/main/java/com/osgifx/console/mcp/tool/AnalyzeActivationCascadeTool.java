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
package com.osgifx.console.mcp.tool;

import static com.osgifx.console.mcp.tool.McpToolUtils.resolveAgent;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.mcp.analyzer.RuntimeImpactAnalyzer;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(
    name = "analyze_activation_cascade",
    description = "Simulates the downstream activation cascade BEFORE starting a bundle or enabling a DS component. Reports bundles and unsatisfied DS components whose references will become satisfied."
)
public class AnalyzeActivationCascadeTool implements McpTool {

    @Reference(cardinality = OPTIONAL, policyOption = GREEDY)
    private volatile Supervisor supervisor;
    @Reference
    private LoggerFactory       factory;
    private FluentLogger        logger;

    @Activate
    void activate() {
        logger = FluentLogger.of(factory.createLogger(getClass().getName()));
    }

    @Override
    public Map<String, Object> inputSchema() {
        return McpToolSchema.builder()
                .arg("targetType", "string", "Type of target to simulate: 'bundle' or 'component'")
                .arg("target", "string",
                        "Bundle ID or symbolic name (for 'bundle'), or DS component name or ID (for 'component')")
                .build();
    }

    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        logger.atInfo().log("Executing AnalyzeActivationCascadeTool");
        final var agent = resolveAgent(supervisor);
        if (agent == null) {
            logger.atWarning().log("Agent is not connected");
            return "Agent is not connected";
        }

        final var targetType = args == null ? null : (String) args.get("targetType");
        final var target     = args == null ? null : (String) args.get("target");
        if (targetType == null || targetType.isBlank() || target == null || target.isBlank()) {
            return "Error: 'targetType' ('bundle' or 'component') and 'target' are required";
        }

        final var allBundles    = agent.getAllBundles();
        final var allComponents = agent.getAllComponents();
        final var normalized    = targetType.strip().toLowerCase(Locale.ROOT);

        if ("bundle".equals(normalized)) {
            final var bundleOpt = RuntimeImpactAnalyzer.findBundle(target, allBundles);
            if (bundleOpt.isEmpty()) {
                return "Error: Bundle not found: " + target;
            }
            final var bundle  = bundleOpt.get();
            final var impacts = RuntimeImpactAnalyzer.calculateBundleActivationCascade(
                    List.of(bundle), allBundles, allComponents);

            final Map<String, Object> response = new LinkedHashMap<>();
            response.put("targetType", "bundle");
            response.put("target", bundle.symbolicName);
            response.put("bundleId", bundle.id);
            response.put("action", "START");
            response.put("impactCount", impacts.size());
            response.put("impacts", impacts);
            return response;
        }

        if ("component".equals(normalized)) {
            final var matchingComponents = RuntimeImpactAnalyzer.findComponents(target, allComponents);
            if (matchingComponents.isEmpty()) {
                return "Error: DS component not found: " + target;
            }
            final var impacts = RuntimeImpactAnalyzer.calculateComponentActivationCascade(
                    matchingComponents, allComponents);

            final Map<String, Object> response = new LinkedHashMap<>();
            response.put("targetType", "component");
            response.put("target", matchingComponents.get(0).name);
            response.put("action", "ENABLE");
            response.put("impactCount", impacts.size());
            response.put("impacts", impacts);
            return response;
        }

        return "Error: Unsupported targetType '" + targetType + "'. Expected 'bundle' or 'component'.";
    }
}
