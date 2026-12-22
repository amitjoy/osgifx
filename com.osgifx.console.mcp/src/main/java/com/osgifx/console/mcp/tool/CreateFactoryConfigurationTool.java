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

import static com.osgifx.console.mcp.tool.McpToolUtils.normalizeJsonValue;
import static com.osgifx.console.mcp.tool.McpToolUtils.resolveAgent;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.agent.dto.ConfigValue;
import com.osgifx.console.agent.dto.XAttributeDefType;
import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(
    name = "create_factory_configuration",
    description = "Creates a new OSGi Factory Configuration instance for the specified 'factoryPid' and 'properties' map."
)
public class CreateFactoryConfigurationTool implements McpTool {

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
                .arg("factoryPid", "string", "The Configuration Factory PID")
                .arg("properties", "object", "Map of configuration properties for the new factory instance")
                .build();
    }

    @SuppressWarnings("unchecked")
    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        logger.atInfo().log("Executing CreateFactoryConfigurationTool");
        final var agent = resolveAgent(supervisor);
        if (agent == null) {
            logger.atWarning().log("Agent is not connected");
            return "Agent is not connected";
        }

        final var factoryPid = args == null ? null : (String) args.get("factoryPid");
        if (factoryPid == null || factoryPid.isBlank()) {
            return "Error: 'factoryPid' cannot be null or blank";
        }

        final var rawProps = (Map<String, Object>) args.getOrDefault("properties", Collections.emptyMap());
        final List<ConfigValue> configValues = new ArrayList<>();
        if (rawProps != null) {
            for (final var entry : rawProps.entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null) {
                    final Object normalized = normalizeJsonValue(entry.getValue());
                    configValues.add(
                            ConfigValue.create(entry.getKey(), normalized, XAttributeDefType.getType(normalized)));
                }
            }
        }

        final var result = agent.createFactoryConfiguration(factoryPid, configValues);
        if (result.result == XResultDTO.ERROR) {
            return "Error creating factory configuration '" + factoryPid + "': " + result.response;
        }
        return result.response;
    }
}
