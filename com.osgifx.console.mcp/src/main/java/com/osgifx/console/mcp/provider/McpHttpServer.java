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

import static org.osgi.service.component.annotations.ReferenceCardinality.MANDATORY;
import static org.osgi.service.component.annotations.ReferencePolicy.STATIC;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.LoggerFactory;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.AttributeType;
import org.osgi.service.metatype.annotations.Designate;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

import com.osgifx.console.mcp.FxMcpServer;
import com.osgifx.console.mcp.provider.McpHttpServer.Configuration;
import com.osgifx.console.mcp.server.McpProtocol;

import io.fusionauth.http.HTTPMethod;
import io.fusionauth.http.server.HTTPHandler;
import io.fusionauth.http.server.HTTPListenerConfiguration;
import io.fusionauth.http.server.HTTPRequest;
import io.fusionauth.http.server.HTTPResponse;
import io.fusionauth.http.server.HTTPServer;

@Designate(ocd = Configuration.class)
@Component(service = FxMcpServer.class)
public class McpHttpServer implements FxMcpServer {

    @ObjectClassDefinition(name = "MCP HTTP Server Configuration", description = "Configuration for the MCP HTTP Server")
    public @interface Configuration {
        @AttributeDefinition(name = "Port", description = "The port to listen on", required = false)
        int port() default 8080;

        @AttributeDefinition(
            name = "Auth Token",
            description = "Optional Bearer token required in the HTTP Authorization header",
            type = AttributeType.PASSWORD,
            required = false
        )
        String authToken() default "";
    }

    @Reference(cardinality = MANDATORY, policy = STATIC)
    private McpServerProvider mcpProvider;

    @Reference
    private LoggerFactory factory;
    private FluentLogger  logger;
    private volatile int  port = 8080;

    // SHA-256 digest of the expected Bearer token (null when authentication is disabled)
    private volatile byte[] expectedTokenDigest;

    private HTTPServer httpServer;

    // Tracks active SSE connections by session ID
    private final Map<String, ConnectionContext> activeSseConnections = new ConcurrentHashMap<>();
    private final Lock                           sseConnectionsLock   = new ReentrantLock();
    private final AtomicLong                     eventIdCounter       = new AtomicLong(0);
    long                                         sseKeepAliveSeconds  = 15L;

    // Helper class to hold response, lock, and condition for each SSE connection
    private static class ConnectionContext {
        final HTTPResponse res;
        final Lock         lock      = new ReentrantLock();
        final Condition    condition = lock.newCondition();
        volatile boolean   closed;

        ConnectionContext(HTTPResponse res) {
            this.res = res;
        }
    }

    int activeSseConnectionCount() {
        return activeSseConnections.size();
    }

    private void closeSseConnection(final String sessionId, final ConnectionContext ctx) {
        if (sessionId != null) {
            activeSseConnections.remove(sessionId, ctx);
        }
        ctx.lock.lock();
        try {
            ctx.closed = true;
            ctx.condition.signalAll();
        } finally {
            ctx.lock.unlock();
        }
    }

    @Activate
    void activate(final Configuration config) {
        logger = FluentLogger.of(factory.createLogger(getClass().getName()));
        applyConfiguration(config);
        // Register notification sender to broadcast to all SSE clients
        mcpProvider.getServer().setNotificationSender(this::broadcast);
    }

    @Modified
    void modified(final Configuration config) {
        applyConfiguration(config);
    }

    private void applyConfiguration(final Configuration config) {
        if (config != null) {
            port = config.port();
            setAuthToken(config.authToken());
        }
    }

    @Override
    public int getPort() {
        return port;
    }

    @Override
    public void setAuthToken(final String authToken) {
        final byte[] newDigest = (authToken == null || authToken.isBlank()) ? null : sha256(authToken.strip());
        final byte[] previous  = expectedTokenDigest;
        expectedTokenDigest    = newDigest;

        if (httpServer != null && !Arrays.equals(previous, newDigest)) {
            closeAllSseConnections();
        }
    }

    @Override
    public boolean isAuthEnabled() {
        return expectedTokenDigest != null;
    }

    @Deactivate
    void deactivate() throws Exception {
        stop();
    }

    @SuppressWarnings("resource")
    @Override
    public void start() throws Exception {
        if (httpServer != null) {
            return;
        }

        // Port availability check because FusionAuth's HTTPServer swallows bind exceptions natively.
        try (var _ = new ServerSocket(port)) {
            // Port is available, closed immediately.
        } catch (final Exception e) {
            throw new RuntimeException("Port " + port + " is already in use or unavailable", e);
        }

        final HTTPHandler handler = (req, res) -> {
            final String path = req.getPath();
            logger.atInfo().log("Incoming Request: %s %s", req.getMethod(), path);

            // Origin validation to prevent DNS rebinding attacks (spec MUST)
            final String origin = req.getHeader("Origin");
            if (origin != null && !isOriginAllowed(origin)) {
                logger.atWarning().log("Rejected request from untrusted origin: %s", origin);
                res.setStatus(403);
                return;
            }

            // CORS Headers — only reflect validated loopback origins (never '*')
            if (origin != null) {
                res.setHeader("Access-Control-Allow-Origin", origin);
                res.setHeader("Vary", "Origin");
                res.setHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
                res.setHeader("Access-Control-Allow-Headers",
                        "Content-Type, Authorization, Accept, MCP-Protocol-Version, Mcp-Session-Id, MCP-Session-Id, Last-Event-ID");
                res.setHeader("Access-Control-Expose-Headers",
                        "MCP-Protocol-Version, Mcp-Session-Id, MCP-Session-Id, WWW-Authenticate");
            }

            if (HTTPMethod.OPTIONS == req.getMethod()) {
                res.setStatus(200);
                return;
            }

            // Optional Bearer token authentication (RFC 6750)
            if (!isAuthorized(req)) {
                logger.atWarning().log("Rejected unauthorized MCP request: %s %s", req.getMethod(), path);
                res.setHeader("WWW-Authenticate", "Bearer realm=\"OSGi.fx MCP Server\"");
                res.setHeader("Content-Type", "application/json");
                res.setStatus(401);
                try {
                    res.getOutputStream()
                            .write(("{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32001,"
                                    + "\"message\":\"Unauthorized: valid Bearer token required\"}}")
                                            .getBytes(StandardCharsets.UTF_8));
                } catch (final IOException _) {
                    // ignore client disconnect
                }
                return;
            }

            // Session termination via DELETE (spec: server MAY return 405)
            if (HTTPMethod.DELETE == req.getMethod()) {
                res.setStatus(405);
                return;
            }

            // Streamable HTTP Endpoint (Legacy OSGi.fx implementation)
            if ("/mcp".equals(path) || path.startsWith("/mcp?")) {
                if (HTTPMethod.POST == req.getMethod()) {
                    handleMessage(req, res, req.getHeader("Mcp-Session-Id"), false);
                    return;
                }
                if (HTTPMethod.GET == req.getMethod() && acceptsEventStream(req)) {
                    handleSseConnection(req, res, false); // false = streamable HTTP mode
                    return;
                }
            }

            // Traditional SSE Endpoint (Expected by Claude Code, Cursor, etc.)
            // No Accept header check — /sse is a dedicated SSE endpoint by convention
            if ("/sse".equals(path) || path.startsWith("/sse?")) {
                if (HTTPMethod.GET == req.getMethod()) {
                    handleSseConnection(req, res, true); // true = traditional SSE mode
                    return;
                }
            }

            // Traditional Message Endpoint
            if ("/messages".equals(path) || path.startsWith("/messages?")) {
                if (HTTPMethod.POST == req.getMethod()) {
                    // Extract session ID from query parameters
                    final Map<String, List<String>> params    = req.getURLParameters();
                    String                          sessionId = null;
                    if (params != null) {
                        // Support both 'sessionId' and 'session_id' for robustness
                        List<String> values = params.get("sessionId");
                        if (values == null) {
                            values = params.get("session_id");
                        }
                        if (values != null && !values.isEmpty()) {
                            sessionId = values.get(0).replaceAll("[\\[\\]]", "");
                        }
                    }
                    handleMessage(req, res, sessionId, true);
                    return;
                }
            }

            logger.atError().log("404 Not Found: %s %s", req.getMethod(), path);
            res.setStatus(404);
        };

        final HTTPListenerConfiguration listenerConfig = new HTTPListenerConfiguration(port);

        httpServer = new HTTPServer().withListener(listenerConfig).withHandler(handler);
        httpServer.start();

        logger.atInfo().log("MCP HTTP Server started at http://localhost:%d/mcp", port);
    }

    @Override
    public void stop() throws Exception {
        if (httpServer != null) {
            httpServer.close();
            httpServer = null;
        }
        closeAllSseConnections();
        logger.atInfo().log("MCP HTTP Server stopped");
    }

    private void closeAllSseConnections() {
        sseConnectionsLock.lock();
        try {
            activeSseConnections.forEach(this::closeSseConnection);
            activeSseConnections.clear();
        } finally {
            sseConnectionsLock.unlock();
        }
    }

    /**
     * Broadcasts a message to all active SSE connections.
     *
     * @param message The JSON-RPC message to send.
     */
    private void broadcast(final String message) {
        final long   eventId = eventIdCounter.incrementAndGet();
        final String sseData = "id: " + eventId + "\nevent: message\ndata: " + message + "\n\n";
        final byte[] bytes   = sseData.getBytes(StandardCharsets.UTF_8);

        // Iterate safely over active connections and evict dead sessions on write error
        activeSseConnections.forEach((sessionId, ctx) -> {
            ctx.lock.lock();
            try {
                if (ctx.closed) {
                    return;
                }
                ctx.res.getOutputStream().write(bytes);
                ctx.res.flush();
            } catch (final IOException e) {
                logger.atWarning().withException(e).log("Failed to broadcast to SSE client; closing session: %s",
                        sessionId);
                closeSseConnection(sessionId, ctx);
            } finally {
                ctx.lock.unlock();
            }
        });
    }

    private void handleSseConnection(final HTTPRequest req, final HTTPResponse res, final boolean isTraditionalMode) {
        try {
            // Log Streamable HTTP headers for debugging/context
            String       sessionId   = req.getHeader("Mcp-Session-Id");
            final String lastEventId = req.getHeader("Last-Event-ID");
            logger.atDebug().log("SSE Connection Request - Session: %s, Last-Event-ID: %s", sessionId, lastEventId);

            // Standard SSE Headers
            res.setHeader("Content-Type", "text/event-stream");
            res.setHeader("Cache-Control", "no-cache");
            res.setHeader("Connection", "keep-alive");

            // Negotiate Protocol Version at the transport level
            final String requestedVersion  = req.getHeader("MCP-Protocol-Version");
            final String negotiatedVersion = McpProtocol.negotiateVersion(requestedVersion);
            res.setHeader("MCP-Protocol-Version", negotiatedVersion);

            // Generate session ID if missing
            if (sessionId == null) {
                sessionId = UUID.randomUUID().toString();
            }
            res.setHeader("Mcp-Session-Id", sessionId);

            res.setStatus(200);
            res.flush(); // Send headers

            // Register connection BEFORE sending the endpoint event to avoid a race condition
            // where the client POSTs to /messages before the connection is tracked.
            final ConnectionContext ctx = new ConnectionContext(res);
            activeSseConnections.put(sessionId, ctx);

            // Traditional SSE requires an endpoint event immediately
            if (isTraditionalMode) {
                // Use relative URI for the endpoint to support proxied/containerized clients properly
                final String endpointUri = String.format("/messages?sessionId=%s", sessionId);

                final long   eventId       = eventIdCounter.incrementAndGet();
                final String endpointEvent = "id: " + eventId + "\nevent: endpoint\ndata: " + endpointUri + "\n\n";
                res.getOutputStream().write(endpointEvent.getBytes(StandardCharsets.UTF_8));
                res.flush();
                logger.atDebug().log("Emitted traditional SSE endpoint: %s", endpointUri);
            }

            // Keep connection open and emit periodic SSE keep-alive comments to detect disconnected sockets
            final byte[] keepAliveBytes = ": keep-alive\n\n".getBytes(StandardCharsets.UTF_8);
            try {
                ctx.lock.lock();
                try {
                    while (!ctx.closed) {
                        final boolean signaled = ctx.condition.await(sseKeepAliveSeconds, TimeUnit.SECONDS);
                        if (!signaled && !ctx.closed) {
                            res.getOutputStream().write(keepAliveBytes);
                            res.flush();
                        }
                    }
                } finally {
                    ctx.lock.unlock();
                }
            } catch (final InterruptedException _) {
                Thread.currentThread().interrupt();
            } finally {
                activeSseConnections.remove(sessionId, ctx);
            }
        } catch (final IOException e) {
            // Client likely disconnected, which is normal behavior
            logger.atDebug().log("SSE Client disconnected");
        }
    }

    private void handleMessage(final HTTPRequest req,
                               final HTTPResponse res,
                               String sessionId,
                               boolean isTraditionalMode) {
        try {
            // Log session context
            logger.atDebug().log("MCP Message - Session: %s", sessionId);

            // Read the JSON body
            final String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

            // Validate MCP-Protocol-Version header for non-initialize requests
            final String protocolVersion = req.getHeader("MCP-Protocol-Version");
            if (protocolVersion != null && !McpProtocol.SUPPORTED_VERSIONS.contains(protocolVersion)
                    && !body.contains("\"method\":\"initialize\"")) {
                res.setHeader("Content-Type", "application/json");
                res.setStatus(400);
                res.getOutputStream()
                        .write(("{\"jsonrpc\":\"2.0\",\"error\":{\"code\":-32600,"
                                + "\"message\":\"Unsupported MCP-Protocol-Version\"}}")
                                        .getBytes(StandardCharsets.UTF_8));
                return;
            }

            // Generate Session ID on initialize if somehow missing
            if (sessionId == null && body.contains("\"method\":\"initialize\"")) {
                sessionId = UUID.randomUUID().toString();
                logger.atDebug().log("Generated new session ID for initialization: %s", sessionId);
            }

            // Delegate to the MCP JSON-RPC Server
            final String responseJson = mcpProvider.getServer().handleMessage(body);

            // Send the response
            if (isTraditionalMode) {
                if (responseJson != null) {
                    final ConnectionContext ctx = activeSseConnections.get(sessionId);
                    if (ctx != null) {
                        final long   eventId = eventIdCounter.incrementAndGet();
                        final String sseData = "id: " + eventId + "\nevent: message\ndata: " + responseJson + "\n\n";
                        ctx.lock.lock();
                        try {
                            if (!ctx.closed) {
                                ctx.res.getOutputStream().write(sseData.getBytes(StandardCharsets.UTF_8));
                                ctx.res.flush();
                            }
                        } catch (final IOException e) {
                            logger.atWarning().withException(e).log("Failed to write to SSE client for session: %s",
                                    sessionId);
                            closeSseConnection(sessionId, ctx);
                        } finally {
                            ctx.lock.unlock();
                        }
                    } else {
                        logger.atWarning().log("SSE Connection not found for session: %s", sessionId);
                    }
                }
                res.setStatus(202);
            } else {
                if (responseJson != null) {
                    res.setHeader("Content-Type", "application/json");
                    // Reflect session ID
                    if (sessionId != null) {
                        res.setHeader("Mcp-Session-Id", sessionId);
                    }

                    // Negotiate Protocol Version at the transport level
                    final String requestedVersion  = req.getHeader("MCP-Protocol-Version");
                    final String negotiatedVersion = McpProtocol.negotiateVersion(requestedVersion);
                    res.setHeader("MCP-Protocol-Version", negotiatedVersion);

                    res.setStatus(200);
                    res.getOutputStream().write(responseJson.getBytes(StandardCharsets.UTF_8));
                } else {
                    // If it was a notification, return 202 Accepted (per spec)
                    res.setStatus(202);
                }
            }
        } catch (final Exception e) {
            logger.atError().withException(e).log("Error handling MCP message");
            res.setStatus(500);
        }
    }

    boolean isOriginAllowed(final String origin) {
        if (origin == null) {
            return true;
        }
        try {
            final URI    uri    = new URI(origin);
            final String scheme = uri.getScheme();
            final String host   = uri.getHost();
            if (scheme == null || host == null || uri.getUserInfo() != null) {
                return false;
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return false;
            }
            return "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "[::1]".equals(host)
                    || "::1".equals(host);
        } catch (final Exception _) {
            return false;
        }
    }

    boolean isAuthorized(final HTTPRequest req) {
        final byte[] expected = expectedTokenDigest;
        if (expected == null) {
            return true;
        }
        final String authHeader = req.getHeader("Authorization");
        if (authHeader == null) {
            return false;
        }
        final String trimmed = authHeader.strip();
        if (trimmed.length() <= 7 || !trimmed.regionMatches(true, 0, "Bearer", 0, 6)
                || !Character.isWhitespace(trimmed.charAt(6))) {
            return false;
        }
        final String providedToken = trimmed.substring(7).strip();
        if (providedToken.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(sha256(providedToken), expected);
    }

    private static byte[] sha256(final String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (final NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private boolean acceptsEventStream(final HTTPRequest req) {
        final String accept = req.getHeader("Accept");
        return accept != null && accept.contains("text/event-stream");
    }
}