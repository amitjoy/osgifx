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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class McpJsonRpcServerTest {

    private McpJsonRpcServer server;
    private Gson             gson;

    @BeforeEach
    public void setUp() {
        gson   = new Gson();
        server = new McpJsonRpcServer(gson);
    }

    // ---- Initialize ----

    @Test
    public void testInitializeReturnsNegotiatedVersion() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}";
        final String response = server.handleMessage(request);

        final JsonObject json   = JsonParser.parseString(response).getAsJsonObject();
        final JsonObject result = json.getAsJsonObject("result");

        assertEquals("2.0", json.get("jsonrpc").getAsString());
        assertEquals("2025-03-26", result.get("protocolVersion").getAsString());
    }

    @Test
    public void testInitializeFallsBackForUnknownVersion() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"1.0.0\"}}";
        final String response = server.handleMessage(request);

        final JsonObject result = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");

        assertEquals("2025-11-25", result.get("protocolVersion").getAsString());
    }

    @Test
    public void testInitializeDeclaresToolsResourcesAndPromptsCapabilities() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}";
        final String response = server.handleMessage(request);

        final JsonObject result       = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");
        final JsonObject capabilities = result.getAsJsonObject("capabilities");

        assertTrue(capabilities.has("tools"));
        assertTrue(capabilities.has("resources"));
        assertTrue(capabilities.has("prompts"));
    }

    @Test
    public void testInitializeContainsServerInfo() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}";
        final String response = server.handleMessage(request);

        final JsonObject result     = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");
        final JsonObject serverInfo = result.getAsJsonObject("serverInfo");

        assertEquals("OSGi.fx", serverInfo.get("name").getAsString());
    }

    @Test
    public void testInitializeContainsInstructions() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2025-03-26\"}}";
        final String response = server.handleMessage(request);

        final JsonObject result = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");

        assertTrue(result.has("instructions"));
        assertFalse(result.get("instructions").getAsString().isEmpty());
    }

    // ---- Notifications ----

    @Test
    public void testInitializedNotificationReturnsNull() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}";
        final String response = server.handleMessage(request);

        assertNull(response);
    }

    // ---- Ping ----

    @Test
    public void testPingReturnsEmptyResult() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        final String response = server.handleMessage(request);

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();

        assertNotNull(json.get("result"));
    }

    // ---- Tools List ----

    @Test
    public void testToolsListReturnsEmptyWhenNoTools() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        final String response = server.handleMessage(request);

        final JsonObject result = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");

        assertEquals(0, result.getAsJsonArray("tools").size());
    }

    @Test
    public void testToolsListReturnsRegisteredTool() {
        server.registerTool("test_tool", "A test tool",
                Map.of("type", "object", "properties", Map.of(), "required", List.of()), _ -> "ok");

        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        final String response = server.handleMessage(request);

        final JsonObject result = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");

        assertEquals(1, result.getAsJsonArray("tools").size());
        assertEquals("test_tool", result.getAsJsonArray("tools").get(0).getAsJsonObject().get("name").getAsString());
    }

    @Test
    public void testToolsListPagination() {
        // Register more than page size tools (page size is 50)
        for (int i = 0; i < 60; i++) {
            server.registerTool("tool_" + i, "Tool " + i,
                    Map.of("type", "object", "properties", Map.of(), "required", List.of()), _ -> "ok");
        }

        // First page
        final String     request1  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        final String     response1 = server.handleMessage(request1);
        final JsonObject result1   = JsonParser.parseString(response1).getAsJsonObject().getAsJsonObject("result");

        assertEquals(50, result1.getAsJsonArray("tools").size());
        assertTrue(result1.has("nextCursor"), "Should have nextCursor");
        assertEquals("50", result1.get("nextCursor").getAsString());

        // Second page
        final String     request2  = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\","
                + "\"params\":{\"cursor\":\"50\"}}";
        final String     response2 = server.handleMessage(request2);
        final JsonObject result2   = JsonParser.parseString(response2).getAsJsonObject().getAsJsonObject("result");

        assertEquals(10, result2.getAsJsonArray("tools").size());
        assertFalse(result2.has("nextCursor"), "Should not have nextCursor on last page");
    }

    @Test
    public void testToolsListInvalidCursorReturnsError() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\","
                + "\"params\":{\"cursor\":\"not-a-number\"}}";
        final String response = server.handleMessage(request);

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();

        assertNotNull(json.get("error"), "Should return error for invalid cursor");
    }

    // ---- Tool Call ----

    @Test
    public void testToolCallExecutesTool() {
        server.registerTool("echo", "Echoes input",
                Map.of("type", "object", "properties", Map.of(), "required", List.of()),
                args -> "hello " + args.get("name"));

        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"echo\",\"arguments\":{\"name\":\"world\"}}}";
        final String response = server.handleMessage(request);

        final JsonObject result = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");

        assertFalse(result.get("isError").getAsBoolean());
        assertTrue(result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString()
                .contains("hello world"));
    }

    @Test
    public void testToolCallNotFound() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"nonexistent\",\"arguments\":{}}}";
        final String response = server.handleMessage(request);

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();

        assertNotNull(json.get("error"));
        assertEquals(-32601, json.getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void testToolCallExecutionErrorReturnsIsErrorTrue() {
        server.registerTool("fail", "Always fails",
                Map.of("type", "object", "properties", Map.of(), "required", List.of()), _ -> {
                    throw new RuntimeException("intentional failure");
                });

        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"fail\",\"arguments\":{}}}";
        final String response = server.handleMessage(request);

        final JsonObject result = JsonParser.parseString(response).getAsJsonObject().getAsJsonObject("result");

        assertTrue(result.get("isError").getAsBoolean());
        assertTrue(result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString()
                .contains("intentional failure"));
    }

    // ---- Error Handling ----

    @Test
    public void testUnknownMethodReturnsError() {
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"unknown/method\"}";
        final String response = server.handleMessage(request);

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();

        assertEquals(-32601, json.getAsJsonObject("error").get("code").getAsInt());
    }

    @Test
    public void testUnknownNotificationMethodReturnsNull() {
        // Notification = no ID
        final String request  = "{\"jsonrpc\":\"2.0\",\"method\":\"unknown/notification\"}";
        final String response = server.handleMessage(request);

        assertNull(response);
    }

    @Test
    public void testInvalidJsonReturnsParseError() {
        final String response = server.handleMessage("not valid json{{{");

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();

        assertEquals(-32700, json.getAsJsonObject("error").get("code").getAsInt());
    }

    // ---- Batch Support ----

    @Test
    public void testBatchRequestProcessesMultipleRequests() {
        final String batch = "[" + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"ping\"}" + "]";

        final String response = server.handleMessage(batch);

        // Response should be a JSON array
        assertTrue(response.startsWith("["));
        final var array = JsonParser.parseString(response).getAsJsonArray();
        assertEquals(2, array.size());
    }

    @Test
    public void testBatchWithNotificationsFiltersNullResponses() {
        final String batch = "[" + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"},"
                + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}" + "]";

        final String response = server.handleMessage(batch);

        final var array = JsonParser.parseString(response).getAsJsonArray();
        assertEquals(1, array.size(), "Only the ping should have a response");
    }

    @Test
    public void testBatchAllNotificationsReturnsNull() {
        final String batch = "[" + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"},"
                + "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}" + "]";

        final String response = server.handleMessage(batch);

        assertNull(response, "All notifications should return null");
    }

    // ---- Tool Removal ----

    @Test
    public void testRemoveToolMakesItUnavailable() {
        server.registerTool("temp", "A temporary tool",
                Map.of("type", "object", "properties", Map.of(), "required", List.of()), _ -> "ok");
        server.removeTool("temp");

        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"temp\",\"arguments\":{}}}";
        final String response = server.handleMessage(request);

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();

        assertNotNull(json.get("error"), "Removed tool should return error");
    }

    // ---- Logging ----

    @Test
    public void testHandleMessageLogsRequestsAndResponses() {
        server.handleMessage("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");

        final var logs = server.getLogs();

        assertEquals(2, logs.size());
        assertEquals(McpLogEntry.Type.REQUEST, logs.get(0).getType());
        assertEquals(McpLogEntry.Type.RESPONSE, logs.get(1).getType());
    }
    @Test
    public void logCircularBufferLimit() {
        for (int i = 0; i < 150; i++) {
            server.handleMessage("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/test" + i + "\"}");
        }
        final var logs = server.getLogs();
        assertEquals(100, logs.size());
    }

    @Test
    public void toolCallWithNullArguments() {
        server.registerTool("testNullArgs", "A test tool",
                Map.of("type", "object", "properties", Map.of(), "required", List.of()), args -> args == null ? "success" : "failed");
        
        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"testNullArgs\",\"arguments\":null}}";
        final String response = server.handleMessage(request);

        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();
        
        assertNotNull(json.get("result"), "Response should be present");
    }

    @Test
    public void resourcesListTemplatesAndReadSupportStaticAndTemplatedUris() {
        server.registerResource("osgifx://bundles", "OSGi Bundles", "All bundles", "application/json",
                () -> List.of(Map.of("id", 0, "symbolicName", "system.bundle")));
        server.registerResourceTemplate("osgifx://bundles/{bundleId}", "Bundle Details", "Single bundle",
                "application/json", uri -> {
                    if (!uri.startsWith("osgifx://bundles/")) {
                        return null;
                    }
                    final String id = uri.substring("osgifx://bundles/".length());
                    if ("999".equals(id)) {
                        throw new McpJsonRpcServer.ResourceNotFoundException(uri);
                    }
                    return Map.of("bundleId", id);
                });

        // 1. resources/list
        final var listRes = JsonParser
                .parseString(server.handleMessage("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"resources/list\"}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("resources");
        assertEquals(1, listRes.size());
        assertEquals("osgifx://bundles", listRes.get(0).getAsJsonObject().get("uri").getAsString());

        // 2. resources/templates/list
        final var tmplRes = JsonParser
                .parseString(server.handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":11,\"method\":\"resources/templates/list\"}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("resourceTemplates");
        assertEquals(1, tmplRes.size());
        assertEquals("osgifx://bundles/{bundleId}", tmplRes.get(0).getAsJsonObject().get("uriTemplate").getAsString());

        // 3. resources/read (static URI)
        final var readStatic = JsonParser
                .parseString(server.handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://bundles\"}}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("contents").get(0).getAsJsonObject();
        assertEquals("osgifx://bundles", readStatic.get("uri").getAsString());
        assertTrue(readStatic.get("text").getAsString().contains("system.bundle"));

        // 4. resources/read (URI template)
        final var readTmpl = JsonParser
                .parseString(server.handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":13,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://bundles/42\"}}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("contents").get(0).getAsJsonObject();
        assertTrue(readTmpl.get("text").getAsString().contains("\"bundleId\":\"42\""));

        // 5. resources/read unknown -> -32002
        final var notFound = JsonParser
                .parseString(server.handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":14,\"method\":\"resources/read\",\"params\":{\"uri\":\"osgifx://bundles/999\"}}"))
                .getAsJsonObject().getAsJsonObject("error");
        assertEquals(-32002, notFound.get("code").getAsInt());
    }

    @Test
    public void promptsListAndGetValidateRequiredArgumentsAndRenderMessages() {
        server.registerPrompt("assess_change_impact", "Pre-flight impact simulation",
                List.of(new McpJsonRpcServer.PromptArgument("target", "Bundle or component", true)),
                args -> List.of(McpJsonRpcServer.PromptMessage.userText("Assess " + args.get("target"))));

        // 1. prompts/list
        final var listRes = JsonParser
                .parseString(server.handleMessage("{\"jsonrpc\":\"2.0\",\"id\":20,\"method\":\"prompts/list\"}"))
                .getAsJsonObject().getAsJsonObject("result").getAsJsonArray("prompts");
        assertEquals(1, listRes.size());
        assertEquals("assess_change_impact", listRes.get(0).getAsJsonObject().get("name").getAsString());

        // 2. prompts/get missing required argument -> -32602
        final var missingArgErr = JsonParser
                .parseString(server.handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":21,\"method\":\"prompts/get\",\"params\":{\"name\":\"assess_change_impact\",\"arguments\":{}}}"))
                .getAsJsonObject().getAsJsonObject("error");
        assertEquals(-32602, missingArgErr.get("code").getAsInt());

        // 3. prompts/get valid -> messages returned
        final var promptRes = JsonParser
                .parseString(server.handleMessage(
                        "{\"jsonrpc\":\"2.0\",\"id\":22,\"method\":\"prompts/get\",\"params\":{\"name\":\"assess_change_impact\",\"arguments\":{\"target\":\"com.example.core\"}}}"))
                .getAsJsonObject().getAsJsonObject("result");
        assertEquals("Pre-flight impact simulation", promptRes.get("description").getAsString());
        assertTrue(promptRes.getAsJsonArray("messages").get(0).getAsJsonObject().getAsJsonObject("content")
                .get("text").getAsString().contains("Assess com.example.core"));
    }

    @Test
    public void registerDuplicateToolOverrides() {
        server.registerTool("duplicateTool", "original", Map.of(), _ -> "original");
        server.registerTool("duplicateTool", "replaced", Map.of(), _ -> "replaced");

        final String request  = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"duplicateTool\",\"arguments\":{}}}";
        final String response = server.handleMessage(request);
        
        final JsonObject json = JsonParser.parseString(response).getAsJsonObject();
        final JsonObject result = json.getAsJsonObject("result");
        final String contentText = result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
        
        assertEquals("replaced", contentText);
    }

    @Test
    public void batchEmptyArrayReturnsNull() {
        final String response = server.handleMessage("[]");
        assertNull(response, "Empty batch should return null");
    }
}
