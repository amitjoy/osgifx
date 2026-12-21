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

import java.util.Locale;
import java.util.Map;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.agent.dto.XRoleDTO.Type;
import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(
    name = "create_user_admin_role",
    description = "Creates a new USER or GROUP role in the OSGi UserAdmin service."
)
public class CreateRoleTool implements McpTool {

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
                .arg("name", "string", "Unique name of the role to create")
                .arg("type", "string", "Role type: 'USER' or 'GROUP'")
                .build();
    }

    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        logger.atInfo().log("Executing CreateRoleTool");
        final var agent = resolveAgent(supervisor);
        if (agent == null) {
            logger.atWarning().log("Agent is not connected");
            return "Agent is not connected";
        }

        final var name    = args == null ? null : (String) args.get("name");
        final var rawType = args == null ? null : (String) args.get("type");
        if (name == null || name.isBlank() || rawType == null || rawType.isBlank()) {
            return "Error: 'name' and 'type' ('USER' or 'GROUP') are required";
        }

        final Type roleType;
        try {
            roleType = Type.valueOf(rawType.strip().toUpperCase(Locale.ROOT));
            if (roleType != Type.USER && roleType != Type.GROUP) {
                return "Error: Role 'type' must be 'USER' or 'GROUP'";
            }
        } catch (final IllegalArgumentException _) {
            return "Error: Invalid role type '" + rawType + "'. Expected 'USER' or 'GROUP'.";
        }

        final var result = agent.createRole(name.strip(), roleType);
        if (result.result == XResultDTO.ERROR) {
            return "Error creating role '" + name + "': " + result.response;
        }
        return result.response;
    }
}
