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

import static org.osgi.service.component.annotations.ReferenceCardinality.OPTIONAL;
import static org.osgi.service.component.annotations.ReferencePolicyOption.GREEDY;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;

import com.osgifx.console.mcp.McpTool;
import com.osgifx.console.mcp.McpToolSchema;
import com.osgifx.console.propertytypes.McpToolDef;
import com.osgifx.console.supervisor.Supervisor;

@Component
@McpToolDef(name = "run_gogo_command", description = "Executes a raw Gogo shell command. STRICTLY RESERVED for advanced diagnostics or when no specific tool exists. State-changing commands are blocked.")
public class ExecGogoCommandsTool implements McpTool {

    private static final Pattern COMMAND_SPLIT_PATTERN = Pattern.compile("[;|\\r\\n{}]+");

    // Mutating Gogo command functions blocked so callers use dedicated auditable MCP tools
    private static final Set<String> BLOCKED_FUNCTIONS = Set.of("shutdown", "halt", "exit", "reboot", "start", "stop",
            "install", "uninstall", "update", "refresh", "resolve", "enable", "disable", "delete", "create", "put",
            "rm", "mv", "cp", "mkdir", "rmdir", "startsocket", "stopsocket", "startmqtt", "stopmqtt", "exec", "sh");

    @Reference(cardinality = OPTIONAL, policyOption = GREEDY)
    private volatile Supervisor supervisor;

    @Reference
    private LoggerFactory factory;
    private FluentLogger  logger;

    @Activate
    void activate() {
        logger = FluentLogger.of(factory.createLogger(getClass().getName()));
    }

    @Override
    public Map<String, Object> inputSchema() {
        return McpToolSchema.builder().arg("command", "string", "The Gogo command to execute (e.g., 'lb', 'scr:list').")
                .build();
    }

    @Override
    public Object execute(final Map<String, Object> args) throws Exception {
        final var command = args == null ? null : (String) args.get("command");
        if (command == null || command.isBlank()) {
            return "Error: Command cannot be null or blank";
        }

        if (logger != null) {
            logger.atInfo().log("Executing Gogo command: %s", command);
        }

        final var currentSupervisor = supervisor;
        final var agent             = currentSupervisor == null ? null : currentSupervisor.getAgent();
        if (agent == null) {
            if (logger != null) {
                logger.atWarning().log("Agent is not connected");
            }
            return "Error: Agent is not connected";
        }

        if (isDangerous(command)) {
            if (logger != null) {
                logger.atWarning().log("Blocked dangerous command: %s", command);
            }
            return "Error: Command blocked by safety policy. " + "State-changing operations are restricted.";
        }

        try {
            final var result = agent.execGogoCommand(command);
            return result == null || result.isBlank() ? "Command executed (no output)." : result;
        } catch (final Exception e) {
            if (logger != null) {
                logger.atError().withException(e).log("Error executing Gogo command");
            }
            return "Error occurred: " + e.getMessage();
        }
    }

    boolean isDangerous(final String cmd) {
        if (cmd == null || cmd.isBlank()) {
            return true;
        }
        final String[] segments = COMMAND_SPLIT_PATTERN.split(cmd);
        boolean        hasToken = false;
        for (final String segment : segments) {
            final String trimmed = segment.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            hasToken = true;
            final int    wsIndex  = findFirstWhitespace(trimmed);
            final String rawVerb  = (wsIndex >= 0 ? trimmed.substring(0, wsIndex) : trimmed)
                    .toLowerCase(Locale.ROOT);
            final int    colonIdx = rawVerb.lastIndexOf(':');
            final String bareVerb = colonIdx >= 0 ? rawVerb.substring(colonIdx + 1) : rawVerb;
            if (BLOCKED_FUNCTIONS.contains(bareVerb)) {
                return true;
            }
        }
        return !hasToken;
    }

    private static int findFirstWhitespace(final String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }
}
