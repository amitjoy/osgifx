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

import static com.osgifx.console.mcp.tool.McpToolUtils.buildMockConditionProperties;
import static com.osgifx.console.mcp.tool.McpToolUtils.normalizeConditionIdentifier;
import static com.osgifx.console.mcp.tool.McpToolUtils.resolveAgent;
import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.Map;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(
    name = "inject_mock_condition",
    description = "Injects a mock OSGi R8 Condition service into the remote framework to satisfy waiting DS components. Accepts 'identifier' (e.g. '(osgi.condition.id=db.ready)' or 'db.ready') and optional 'properties'."
)
public class InjectMockConditionTool implements McpTool {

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
                .arg("identifier", "string",
                        "Condition target filter or ID (e.g. '(osgi.condition.id=db.ready)' or 'db.ready')")
                .optionalArg("properties", "object",
                        "Optional service properties registered on the mock Condition service")
                .build();
    }

    @SuppressWarnings("unchecked")
    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        logger.atInfo().log("Executing InjectMockConditionTool");
        final var agent = resolveAgent(supervisor);
        if (agent == null) {
            logger.atWarning().log("Agent is not connected");
            return "Agent is not connected";
        }

        final var rawIdentifier = args == null ? null : (String) args.get("identifier");
        if (rawIdentifier == null || rawIdentifier.isBlank()) {
            return "Error: 'identifier' cannot be null or blank";
        }

        final var normalizedId  = normalizeConditionIdentifier(rawIdentifier);
        final var explicitProps = (Map<String, Object>) args.get("properties");
        final var props         = buildMockConditionProperties(rawIdentifier, explicitProps);

        final var result = agent.injectMockCondition(normalizedId, props);
        if (result.result == XResultDTO.ERROR) {
            return "Error injecting mock condition '" + normalizedId + "': " + result.response;
        }
        return result.response;
    }
}
