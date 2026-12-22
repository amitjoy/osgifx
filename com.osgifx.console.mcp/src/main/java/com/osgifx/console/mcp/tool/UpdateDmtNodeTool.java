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

import java.util.Locale;
import java.util.Map;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.agent.dto.DmtDataType;
import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(
    name = "update_dmt_node",
    description = "Updates the value of a leaf node in the OSGi Device Management Tree (DMT) using 'uri', 'value', and 'format' (STRING, INTEGER, LONG, FLOAT, BOOLEAN, XML, DATE, TIME, DATE_TIME)."
)
public class UpdateDmtNodeTool implements McpTool {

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
                .arg("uri", "string", "The DMT leaf node URI to update")
                .arg("value", "string", "The new value to set on the DMT node")
                .optionalArg("format", "string",
                        "DMT data format (default: STRING; options: STRING, INTEGER, LONG, FLOAT, BOOLEAN, XML, DATE, TIME, DATE_TIME)")
                .build();
    }

    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        logger.atInfo().log("Executing UpdateDmtNodeTool");
        final var agent = resolveAgent(supervisor);
        if (agent == null) {
            logger.atWarning().log("Agent is not connected");
            return "Agent is not connected";
        }

        final var uri   = args == null ? null : (String) args.get("uri");
        final var value = args == null ? null : normalizeJsonValue(args.get("value"));
        if (uri == null || uri.isBlank() || value == null) {
            return "Error: 'uri' and 'value' are required";
        }

        final var rawFormat = (String) args.get("format");
        final DmtDataType format;
        try {
            format = (rawFormat == null || rawFormat.isBlank()) ? DmtDataType.STRING
                    : DmtDataType.valueOf(rawFormat.strip().toUpperCase(Locale.ROOT));
        } catch (final IllegalArgumentException _) {
            return "Error: Invalid DMT format '" + rawFormat + "'";
        }

        final var result = agent.updateDmtNode(uri.strip(), value, format);
        if (result.result == XResultDTO.ERROR) {
            return "Error updating DMT node '" + uri + "': " + result.response;
        }
        return result.response;
    }
}
