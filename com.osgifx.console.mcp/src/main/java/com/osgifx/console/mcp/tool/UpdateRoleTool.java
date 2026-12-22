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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.agent.dto.XRoleDTO;
import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(
    name = "update_user_admin_role",
    description = "Updates properties, credentials (for USER), or basic/required member names (for GROUP) on an existing OSGi UserAdmin role. Omitted fields are preserved."
)
public class UpdateRoleTool implements McpTool {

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
                .arg("name", "string", "Name of the existing UserAdmin role to update")
                .optionalArg("properties", "object", "Updated role properties map")
                .optionalArg("credentials", "object", "Updated user credentials map (for USER roles)")
                .optionalArgArray("basicMembers", "string", "Basic member role names (for GROUP roles)")
                .optionalArgArray("requiredMembers", "string", "Required member role names (for GROUP roles)")
                .build();
    }

    @SuppressWarnings("unchecked")
    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        logger.atInfo().log("Executing UpdateRoleTool");
        final var agent = resolveAgent(supervisor);
        if (agent == null) {
            logger.atWarning().log("Agent is not connected");
            return "Agent is not connected";
        }

        final var name = args == null ? null : (String) args.get("name");
        if (name == null || name.isBlank()) {
            return "Error: 'name' is required";
        }

        final var allRoles = agent.getAllRoles();
        final var existing = allRoles == null ? null
                : allRoles.stream().filter(r -> name.strip().equals(r.name)).findFirst().orElse(null);
        if (existing == null) {
            return "Error: Role '" + name + "' not found";
        }

        final var dto = new XRoleDTO();
        dto.name = existing.name;
        dto.type = existing.type;

        dto.properties  = args.containsKey("properties")
                ? sanitizeMap((Map<String, Object>) args.get("properties"))
                : existing.properties;
        dto.credentials = args.containsKey("credentials")
                ? sanitizeMap((Map<String, Object>) args.get("credentials"))
                : null; // null keeps existing credentials untouched in XUserAdmin

        dto.basicMembers    = args.containsKey("basicMembers")
                ? toMemberDtos((List<String>) args.get("basicMembers"))
                : existing.basicMembers;
        dto.requiredMembers = args.containsKey("requiredMembers")
                ? toMemberDtos((List<String>) args.get("requiredMembers"))
                : existing.requiredMembers;

        final var result = agent.updateRole(dto);
        if (result.result == XResultDTO.ERROR) {
            return "Error updating role '" + name + "': " + result.response;
        }
        return result.response;
    }

    private static Map<String, Object> sanitizeMap(final Map<String, Object> raw) {
        if (raw == null) {
            return null;
        }
        final Map<String, Object> clean = new LinkedHashMap<>();
        raw.forEach((k, v) -> {
            if (k != null && !k.isBlank() && v != null) {
                clean.put(k.strip(), normalizeJsonValue(v));
            }
        });
        return clean;
    }

    private static List<XRoleDTO> toMemberDtos(final List<String> names) {
        if (names == null) {
            return null;
        }
        final List<XRoleDTO> members = new ArrayList<>(names.size());
        for (final String memberName : names) {
            if (memberName != null && !memberName.isBlank()) {
                final var member = new XRoleDTO();
                member.name = memberName.strip();
                members.add(member);
            }
        }
        return members;
    }
}
