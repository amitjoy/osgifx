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
package com.osgifx.console.mcp.server;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import com.google.gson.Gson;

/**
 * A lightweight implementation of an MCP (Model Context Protocol) Server.
 * <p>
 * This class handles:
 * <ul>
 * <li>JSON-RPC 2.0 Request/Response parsing (via GSON)</li>
 * <li>MCP Protocol Handshakes (initialize, notifications)</li>
 * <li>Tool Registration and Execution</li>
 * </ul>
 * <p>
 * It communicates using pure JSON strings, making it transport-agnostic (works
 * over Stdio, Socket, etc.).
 *
 * @see JsonRpc
 */
public class McpJsonRpcServer {

    public static final class ResourceNotFoundException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public ResourceNotFoundException(final String uri) {
            super("Resource not found: " + uri);
        }
    }

    public record PromptArgument(String name, String description, boolean required) {
    }

    public record ResourceSnapshot(String uri, String name, String description, String mimeType, boolean isTemplate) {
    }

    public record PromptSnapshot(String name, String description, List<PromptArgument> arguments) {
    }

    public record PromptMessage(String role, Map<String, Object> content) {
        public static PromptMessage userText(final String text) {
            return new PromptMessage("user", Map.of("type", "text", "text", text));
        }
    }

    private final Gson                                  gson;
    private final Map<String, ToolRegistration>         tools             = new ConcurrentHashMap<>();
    private final Map<String, ResourceRegistration>     resources         = new LinkedHashMap<>();
    private final List<ResourceTemplateRegistration>    resourceTemplates = new CopyOnWriteArrayList<>();
    private final Map<String, PromptRegistration>       prompts           = new LinkedHashMap<>();
    private Consumer<String>                            notificationSender;
    // Circular buffer for logs
    private final List<McpLogEntry> logs  = new ArrayList<>();
    private static final int        LIMIT = 100;

    public McpJsonRpcServer(final Gson gson) {
        this.gson = gson;
    }

    public synchronized void addLog(final McpLogEntry.Type type, final String content) {
        if (logs.size() >= LIMIT) {
            logs.remove(0);
        }
        logs.add(new McpLogEntry(type, content));
    }

    public synchronized List<McpLogEntry> getLogs() {
        return new ArrayList<>(logs);
    }

    public void setNotificationSender(final Consumer<String> notificationSender) {
        this.notificationSender = notificationSender;
    }

    // --- API ---

    /**
     * Registers a new tool capability with this server.
     *
     * @param name The unique name of the tool (e.g. "list_bundles").
     * @param description A human/AI-readable description of what the tool does.
     * @param inputSchema A JSON Schema map defining the expected arguments.
     * @param handler A function that executes the tool logic.
     */
    public void registerTool(final String name,
                             final String description,
                             final Map<String, Object> inputSchema,
                             final Function<Map<String, Object>, Object> handler) {
        tools.put(name, new ToolRegistration(name, description, inputSchema, handler));
        notifyToolsListChanged();
    }

    public void removeTool(final String name) {
        tools.remove(name);
        notifyToolsListChanged();
    }

    public List<Map<String, Object>> getTools() {
        final List<Map<String, Object>> toolList = new ArrayList<>();
        for (final ToolRegistration t : tools.values()) {
            toolList.add(Map.of("name", t.name, "description", t.description, "inputSchema", t.inputSchema));
        }
        toolList.sort(Comparator.comparing(m -> String.valueOf(m.get("name"))));
        return toolList;
    }

    private void notifyToolsListChanged() {
        sendNotification("notifications/tools/list_changed");
    }

    public synchronized void registerResource(final String uri,
                                              final String name,
                                              final String description,
                                              final String mimeType,
                                              final Supplier<Object> reader) {
        resources.put(uri, new ResourceRegistration(uri, name, description, mimeType, reader));
        sendNotification("notifications/resources/list_changed");
    }

    public synchronized void removeResource(final String uri) {
        resources.remove(uri);
        sendNotification("notifications/resources/list_changed");
    }

    public void registerResourceTemplate(final String uriTemplate,
                                         final String name,
                                         final String description,
                                         final String mimeType,
                                         final Function<String, Object> reader) {
        resourceTemplates.add(new ResourceTemplateRegistration(uriTemplate, name, description, mimeType, reader));
    }

    public void clearResources() {
        synchronized (this) {
            resources.clear();
        }
        resourceTemplates.clear();
    }

    public List<ResourceSnapshot> getResources() {
        final List<ResourceSnapshot> list = new ArrayList<>();
        synchronized (this) {
            for (final ResourceRegistration r : resources.values()) {
                list.add(new ResourceSnapshot(r.uri(), r.name(), r.description(), r.mimeType(), false));
            }
        }
        for (final ResourceTemplateRegistration rt : resourceTemplates) {
            list.add(new ResourceSnapshot(rt.uriTemplate(), rt.name(), rt.description(), rt.mimeType(), true));
        }
        return list;
    }

    public synchronized void registerPrompt(final String name,
                                            final String description,
                                            final List<PromptArgument> arguments,
                                            final Function<Map<String, String>, List<PromptMessage>> generator) {
        prompts.put(name, new PromptRegistration(name, description,
                arguments == null ? List.of() : List.copyOf(arguments), generator));
        sendNotification("notifications/prompts/list_changed");
    }

    public synchronized void removePrompt(final String name) {
        prompts.remove(name);
        sendNotification("notifications/prompts/list_changed");
    }

    public synchronized void clearPrompts() {
        prompts.clear();
    }

    public synchronized List<PromptSnapshot> getPrompts() {
        final List<PromptSnapshot> list = new ArrayList<>(prompts.size());
        for (final PromptRegistration p : prompts.values()) {
            list.add(new PromptSnapshot(p.name(), p.description(), p.arguments()));
        }
        return list;
    }

    private void sendNotification(final String method) {
        if (notificationSender != null) {
            notificationSender.accept("{\"jsonrpc\":\"2.0\",\"method\":\"" + method + "\"}");
        }
    }

    /**
     * Processes an incoming JSON-RPC message string.
     * Supports both single requests and JSON-RPC batch arrays (per 2025-03-26 spec).
     *
     * @param jsonBody The raw JSON string received from the transport.
     * @return A JSON string response (success, error, or null if no response needed).
     */
    public String handleMessage(final String jsonBody) {
        addLog(McpLogEntry.Type.REQUEST, jsonBody);

        try {
            final String trimmed = jsonBody.trim();
            String       response;

            if (trimmed.startsWith("[")) {
                response = handleBatch(trimmed);
            } else {
                response = processSingleRequest(trimmed);
            }

            if (response != null) {
                addLog(McpLogEntry.Type.RESPONSE, response);
            }
            return response;
        } catch (final Exception _) {
            final var err = error(null, -32700, "Parse error");
            addLog(McpLogEntry.Type.RESPONSE, err);
            return err;
        }
    }

    private String handleBatch(final String jsonBody) {
        final com.google.gson.JsonArray batch     = gson.fromJson(jsonBody, com.google.gson.JsonArray.class);
        final List<String>              responses = new ArrayList<>();
        for (final var element : batch) {
            final String singleResponse = processSingleRequest(element.toString());
            if (singleResponse != null) {
                responses.add(singleResponse);
            }
        }
        if (responses.isEmpty()) {
            return null;
        }
        return "[" + String.join(",", responses) + "]";
    }

    private String processSingleRequest(final String jsonBody) {
        JsonRpc.Request req;
        try {
            req = gson.fromJson(jsonBody, JsonRpc.Request.class);
        } catch (final Exception _) {
            return error(null, -32700, "Parse error");
        }
        if (req == null || req.method == null || req.method.isBlank()) {
            return error(req == null ? null : req.id, -32600, "Invalid Request");
        }

        try {
            switch (req.method) {
                case "initialize":
                    return handleInitialize(req);
                case "notifications/initialized":
                    return null;
                case "tools/list":
                    return handleListTools(req);
                case "tools/call":
                    return handleToolCall(req);
                case "resources/list":
                    return handleListResources(req);
                case "resources/templates/list":
                    return handleListResourceTemplates(req);
                case "resources/read":
                    return handleReadResource(req);
                case "prompts/list":
                    return handleListPrompts(req);
                case "prompts/get":
                    return handleGetPrompt(req);
                case "ping":
                    return success(req.id, Map.of());
                default:
                    return req.id == null ? null : error(req.id, -32601, "Method not found: " + req.method);
            }
        } catch (final Exception e) {
            return error(req.id, -32000, "Server error: " + e.getMessage());
        }
    }

    // --- Handlers ---

    private String handleInitialize(final JsonRpc.Request req) {
        // Extract the client's requested version
        String clientVersion = null;
        if (req.params != null && req.params.containsKey("protocolVersion")) {
            clientVersion = (String) req.params.get("protocolVersion");
        }

        // Negotiate the protocol version
        final String negotiatedVersion = McpProtocol.negotiateVersion(clientVersion);

        // Declare supported capabilities: tools, resources, and prompts
        final var capabilities = Map.of(
                "tools", Map.of("listChanged", true),
                "resources", Map.of("subscribe", false, "listChanged", true),
                "prompts", Map.of("listChanged", true));

        final var result = new HashMap<String, Object>();
        result.put("protocolVersion", negotiatedVersion);
        result.put("capabilities", capabilities);
        result.put("serverInfo", Map.of("name", "OSGi.fx", "version", "3.2.0"));
        result.put("instructions",
                "OSGi.fx MCP server provides tools, read-only osgifx:// resources, and curated diagnostic prompts "
                        + "for inspecting and managing remote OSGi runtimes. Run analyze_blast_radius or "
                        + "analyze_activation_cascade before mutating bundles or DS components.");
        return success(req.id, result);
    }

    private String handleListTools(final JsonRpc.Request req) {
        return paginateList(req, "tools", getTools());
    }

    @SuppressWarnings("unchecked")
    private String handleToolCall(final JsonRpc.Request req) {
        if (req.params == null) {
            return error(req.id, -32602, "Missing params");
        }
        final String              name = (String) req.params.get("name");
        final Map<String, Object> args = (Map<String, Object>) req.params.get("arguments");

        final ToolRegistration tool = name == null ? null : tools.get(name);
        if (tool == null) {
            return error(req.id, -32601, "Tool not found");
        }

        try {
            final Object result = tool.handler.apply(args);

            String text;
            if (result instanceof String string) {
                text = string;
            } else if (result instanceof byte[] bytes) {
                text = Base64.getEncoder().encodeToString(bytes);
            } else {
                text = gson.toJson(result);
            }

            return success(req.id, Map.of("content", List.of(Map.of("type", "text", "text", text)), "isError", false));
        } catch (final Exception e) {
            // Application error (e.g., bundle not found) is still a valid protocol response
            return success(req.id, Map.of("content",
                    List.of(Map.of("type", "text", "text", "Error: " + e.getMessage())), "isError", true));
        }
    }

    private String handleListResources(final JsonRpc.Request req) {
        final List<Map<String, Object>> allResources = new ArrayList<>();
        synchronized (this) {
            for (final ResourceRegistration r : resources.values()) {
                final var entry = new LinkedHashMap<String, Object>();
                entry.put("uri", r.uri);
                entry.put("name", r.name);
                entry.put("description", r.description);
                entry.put("mimeType", r.mimeType);
                allResources.add(entry);
            }
        }
        return paginateList(req, "resources", allResources);
    }

    private String handleListResourceTemplates(final JsonRpc.Request req) {
        final List<Map<String, Object>> templates = new ArrayList<>();
        for (final ResourceTemplateRegistration rt : resourceTemplates) {
            final var entry = new LinkedHashMap<String, Object>();
            entry.put("uriTemplate", rt.uriTemplate);
            entry.put("name", rt.name);
            entry.put("description", rt.description);
            entry.put("mimeType", rt.mimeType);
            templates.add(entry);
        }
        return paginateList(req, "resourceTemplates", templates);
    }

    private String handleReadResource(final JsonRpc.Request req) {
        if (req.params == null || !(req.params.get("uri") instanceof String uri) || uri.isBlank()) {
            return error(req.id, -32602, "Missing required parameter: uri");
        }

        final ResourceRegistration exact;
        synchronized (this) {
            exact = resources.get(uri);
        }

        try {
            if (exact != null) {
                final Object contentValue = exact.reader.get();
                return success(req.id, Map.of("contents", List.of(formatResourceContent(uri, exact.mimeType, contentValue))));
            }

            for (final ResourceTemplateRegistration template : resourceTemplates) {
                final Object matched = template.reader.apply(uri);
                if (matched != null) {
                    return success(req.id, Map.of("contents", List.of(formatResourceContent(uri, template.mimeType, matched))));
                }
            }
            return error(req.id, -32002, "Resource not found: " + uri);
        } catch (final ResourceNotFoundException _) {
            return error(req.id, -32002, "Resource not found: " + uri);
        } catch (final Exception e) {
            return error(req.id, -32000, "Failed to read resource '" + uri + "': " + e.getMessage());
        }
    }

    private Map<String, Object> formatResourceContent(final String uri, final String mimeType, final Object value) {
        final var content = new LinkedHashMap<String, Object>();
        content.put("uri", uri);
        content.put("mimeType", mimeType);
        if (value instanceof byte[] bytes && !"text/plain".equalsIgnoreCase(mimeType)
                && !"application/json".equalsIgnoreCase(mimeType)) {
            content.put("blob", Base64.getEncoder().encodeToString(bytes));
        } else if (value instanceof String str) {
            content.put("text", str);
        } else {
            content.put("text", gson.toJson(value));
        }
        return content;
    }

    private String handleListPrompts(final JsonRpc.Request req) {
        final List<Map<String, Object>> allPrompts = new ArrayList<>();
        synchronized (this) {
            for (final PromptRegistration p : prompts.values()) {
                final List<Map<String, Object>> argsList = new ArrayList<>(p.arguments.size());
                for (final PromptArgument arg : p.arguments) {
                    final var argMap = new LinkedHashMap<String, Object>();
                    argMap.put("name", arg.name());
                    argMap.put("description", arg.description());
                    argMap.put("required", arg.required());
                    argsList.add(argMap);
                }
                final var entry = new LinkedHashMap<String, Object>();
                entry.put("name", p.name);
                entry.put("description", p.description);
                entry.put("arguments", argsList);
                allPrompts.add(entry);
            }
        }
        return paginateList(req, "prompts", allPrompts);
    }

    @SuppressWarnings("unchecked")
    private String handleGetPrompt(final JsonRpc.Request req) {
        if (req.params == null || !(req.params.get("name") instanceof String name) || name.isBlank()) {
            return error(req.id, -32602, "Missing required parameter: name");
        }

        final PromptRegistration prompt;
        synchronized (this) {
            prompt = prompts.get(name);
        }
        if (prompt == null) {
            return error(req.id, -32602, "Unknown prompt: " + name);
        }

        final Map<String, Object> rawArgs   = (Map<String, Object>) req.params.get("arguments");
        final Map<String, String> stringMap = new LinkedHashMap<>();
        if (rawArgs != null) {
            rawArgs.forEach((k, v) -> {
                if (k != null && v != null) {
                    stringMap.put(k, String.valueOf(v));
                }
            });
        }

        for (final PromptArgument argDef : prompt.arguments) {
            if (argDef.required()) {
                final String val = stringMap.get(argDef.name());
                if (val == null || val.isBlank()) {
                    return error(req.id, -32602, "Missing required prompt argument: " + argDef.name());
                }
            }
        }

        final List<PromptMessage>       generated = prompt.generator.apply(Collections.unmodifiableMap(stringMap));
        final List<Map<String, Object>> messages  = new ArrayList<>(generated.size());
        for (final PromptMessage msg : generated) {
            messages.add(Map.of("role", msg.role(), "content", msg.content()));
        }

        final var result = new LinkedHashMap<String, Object>();
        result.put("description", prompt.description);
        result.put("messages", messages);
        return success(req.id, result);
    }

    private String paginateList(final JsonRpc.Request req,
                                final String resultKey,
                                final List<Map<String, Object>> items) {
        int startIndex = 0;
        if (req.params != null && req.params.containsKey("cursor")) {
            try {
                startIndex = Integer.parseInt((String) req.params.get("cursor"));
            } catch (final Exception _) {
                return error(req.id, -32602, "Invalid cursor");
            }
            if (startIndex < 0 || startIndex >= items.size()) {
                startIndex = 0;
            }
        }

        final int pageSize = 50;
        final int endIndex = Math.min(startIndex + pageSize, items.size());
        final var page     = items.subList(startIndex, endIndex);
        final var result   = new HashMap<String, Object>();
        result.put(resultKey, page);
        if (endIndex < items.size()) {
            result.put("nextCursor", String.valueOf(endIndex));
        }
        return success(req.id, result);
    }

    // --- Helpers (Same as before) ---
    private String success(final Object id, final Object result) {
        final var res = new JsonRpc.Response();
        res.id     = id;
        res.result = result;
        return gson.toJson(res);
    }

    private String error(final Object id, final int code, final String msg) {
        final var res = new JsonRpc.Response();
        res.id    = id;
        res.error = new JsonRpc.Error(code, msg);
        return gson.toJson(res);
    }

    // Internal Registration Class
    private static class ToolRegistration {
        String                                name;
        String                                description;
        Map<String, Object>                   inputSchema;
        Function<Map<String, Object>, Object> handler;

        ToolRegistration(final String name,
                         final String description,
                         final Map<String, Object> inputSchema,
                         final Function<Map<String, Object>, Object> handler) {
            this.name        = name;
            this.description = description;
            this.inputSchema = inputSchema;
            this.handler     = handler;
        }
    }

    private record ResourceRegistration(String uri,
                                        String name,
                                        String description,
                                        String mimeType,
                                        Supplier<Object> reader) {
    }

    private record ResourceTemplateRegistration(String uriTemplate,
                                                String name,
                                                String description,
                                                String mimeType,
                                                Function<String, Object> reader) {
    }

    private record PromptRegistration(String name,
                                      String description,
                                      List<PromptArgument> arguments,
                                      Function<Map<String, String>, List<PromptMessage>> generator) {
    }
}