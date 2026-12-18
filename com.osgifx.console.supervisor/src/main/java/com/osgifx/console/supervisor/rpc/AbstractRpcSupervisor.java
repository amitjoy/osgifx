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
package com.osgifx.console.supervisor.rpc;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.hivemq.client.mqtt.mqtt5.message.connect.Mqtt5ConnectRestrictions.DEFAULT_MAXIMUM_PACKET_SIZE;
import static com.hivemq.client.mqtt.mqtt5.message.connect.Mqtt5ConnectRestrictions.DEFAULT_SEND_MAXIMUM_PACKET_SIZE;
import static com.osgifx.console.supervisor.rpc.AbstractRpcSupervisor.MqttConfig.MAX_CONCURRENT_MSG_TO_RECEIVE;
import static com.osgifx.console.supervisor.rpc.AbstractRpcSupervisor.MqttConfig.MAX_CONCURRENT_MSG_TO_SEND;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static org.osgi.service.condition.Condition.CONDITION_ID;
import static org.osgi.service.condition.Condition.INSTANCE;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.lang.reflect.Proxy;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLSocketFactory;

import org.apache.aries.component.dsl.OSGi;
import org.apache.aries.component.dsl.OSGiResult;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.condition.Condition;
import org.osgi.util.tracker.ServiceTracker;

import com.google.common.base.Strings;
import com.google.mu.util.concurrent.Retryer;
import com.google.mu.util.concurrent.Retryer.Delay;
import com.osgifx.console.agent.rpc.RemoteRPC;
import com.osgifx.console.agent.rpc.mqtt.MqttRPC;
import com.osgifx.console.agent.rpc.socket.SocketRPC;
import com.osgifx.console.api.RpcProgressTracker;
import com.osgifx.console.api.RpcTrackingProxy;
import com.osgifx.console.supervisor.MqttConnection;
import com.osgifx.console.supervisor.SocketConnection;
import com.osgifx.console.supervisor.rpc.TokenProvider.TokenConfigDTO;
import com.osgifx.console.util.configuration.ConfigHelper;

import in.bytehue.messaging.mqtt5.api.MqttClient;
import in.bytehue.messaging.mqtt5.api.MqttMessageConstants;

public abstract class AbstractRpcSupervisor<S, A> {

    @interface MqttConfig {
        final int MAX_CONCURRENT_MSG_TO_SEND    = 5;
        final int MAX_CONCURRENT_MSG_TO_RECEIVE = 5;
        final int DEFAULT_KEEP_ALIVE_INTERVAL   = 60;

        String id();

        String server();

        int port();

        boolean activeMode();

        boolean cleanStart();

        boolean automaticReconnectWithDefaultConfig();

        boolean useSessionExpiry();

        int sessionExpiryInterval();

        boolean simpleAuth();

        String username();

        String password();

        int sendMaximum();

        int receiveMaximum();

        int keepAliveInterval();

        int maximumPacketSize();

        int sendMaximumPacketSize();

        String[] connectedListenerFilters();

        String[] disconnectedListenerFilters();

        String osgi_ds_satisfying_condition_target();
    }

    private static final int    SOCKET_RPC_BACKOFF_LIMIT      = 4;
    private static final double SOCKET_RPC_BACKOFF_MULTIPLIER = 1.5d;
    private static final long   DEFAULT_MQTT_TIMEOUT_MS       = 5_000L;

    private A                    agent;
    private A                    rawAgent;              // Unwrapped agent for internal use
    private OSGiResult           mqttMessagingCondition;
    protected int                port;
    protected int                timeout;
    protected String             host;
    protected RemoteRPC<S, A>    remoteRPC;
    protected volatile int       exitCode;
    protected BundleContext      bundleContext;
    protected RpcProgressTracker rpcProgressTracker;

    protected void connectToSocket(final Class<A> agent,
                                   final S supervisor,
                                   final SocketConnection socketConnection) throws Exception {

        checkArgument(timeout > -1, "timeout cannot be less than -1");
        checkNotNull(supervisor, "'supervisor' cannot be null");
        checkNotNull(socketConnection.host(), "'host' cannot be null");

        host    = socketConnection.host();
        port    = socketConnection.port();
        timeout = socketConnection.timeout();

        new Retryer().upon(ConnectException.class,
                Delay.ofMillis(timeout).exponentialBackoff(SOCKET_RPC_BACKOFF_MULTIPLIER, SOCKET_RPC_BACKOFF_LIMIT))
                .retryBlockingly(() -> {
                    try {
                        SSLSocketFactory sf = null;
                        if (socketConnection.trustStore() != null && socketConnection.trustStorePassword() != null) {
                            try {
                                System.setProperty("javax.net.ssl.trustStore", socketConnection.trustStore());
                                System.setProperty("javax.net.ssl.trustStorePassword",
                                        socketConnection.trustStorePassword());
                                System.setProperty("javax.net.ssl.trustStoreType", "JKS");

                                sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
                            } catch (final Exception e) {
                                throw new ConnectException("SSL/TLS configuration failed: " + e.getMessage());
                            }
                        }
                        final var socket = sf == null ? new Socket() : sf.createSocket();
                        try {
                            socket.connect(new InetSocketAddress(host, port), Math.max(timeout, 0));
                        } catch (final SocketTimeoutException _) {
                            throw new ConnectException("Connection timeout: Unable to reach " + host + ":" + port
                                    + " (check if agent is running and network is accessible)");
                        } catch (final ConnectException _) {
                            throw new ConnectException("Connection refused: Agent not listening on " + host + ":" + port
                                    + " (check if agent is running)");
                        } catch (final UnknownHostException _) {
                            throw new ConnectException("Unknown host: Cannot resolve hostname '" + host + "'");
                        }

                        final var password = socketConnection.password();
                        if (!Strings.isNullOrEmpty(password)) {
                            socket.setSoTimeout(5000);
                            final var out = new DataOutputStream(socket.getOutputStream());
                            final var in = new DataInputStream(socket.getInputStream());
                            out.writeUTF(password);
                            out.flush();
                            final var response = in.readUTF();
                            if (!"AUTH_OK".equals(response)) {
                                throw new ConnectException("Authentication failed: Invalid password or agent not configured for authentication");
                            }
                            socket.setSoTimeout(0); // infinite timeout after handshake
                        }

                        final var executor = newFixedThreadPool("fx-supervisor-socket-");
                        remoteRPC = new SocketRPC<>(bundleContext, agent, supervisor, socket, executor);
                        this.setRemoteRPC(remoteRPC, agent);
                        remoteRPC.open();
                        return null;
                    } catch (final ConnectException e) {
                        clearSSLProperties();
                        throw e;
                    }
                });
    }

    protected void connectToMQTT(final BundleContext bundleContext,
                                 final ConfigurationAdmin configurationAdmin,
                                 final Class<A> agent,
                                 final S supervisor,
                                 final MqttConnection connection,
                                 final String conditionIdPrefix) throws Exception {

        disconnectMqtt();

        final var resolvedPassword = resolveMqttPassword(connection);
        final var conditionID      = conditionIdPrefix + "-" + UUID.randomUUID();
        final var ch               = new ConfigHelper<>(MqttConfig.class, configurationAdmin);

        ch.read(MqttMessageConstants.ConfigurationPid.CLIENT);
        ch.getProperties().remove("automaticReconnect");
        ch.set(ch.d().id(), connection.clientId());
        ch.set(ch.d().server(), connection.server());
        ch.set(ch.d().port(), connection.port());
        ch.set(ch.d().activeMode(), false);
        ch.set(ch.d().cleanStart(), true);
        ch.set(ch.d().automaticReconnectWithDefaultConfig(), false);
        ch.set(ch.d().useSessionExpiry(), false);
        ch.set(ch.d().sessionExpiryInterval(), 0);
        // Credentials are supplied exclusively in memory via MqttClient.connect(username, password)
        ch.set(ch.d().simpleAuth(), false);
        ch.set(ch.d().username(), "");
        ch.set(ch.d().password(), "");
        ch.set(ch.d().sendMaximum(), MAX_CONCURRENT_MSG_TO_SEND);
        ch.set(ch.d().receiveMaximum(), MAX_CONCURRENT_MSG_TO_RECEIVE);
        ch.set(ch.d().maximumPacketSize(), DEFAULT_MAXIMUM_PACKET_SIZE);
        ch.set(ch.d().keepAliveInterval(), MqttConfig.DEFAULT_KEEP_ALIVE_INTERVAL);
        ch.set(ch.d().sendMaximumPacketSize(), DEFAULT_SEND_MAXIMUM_PACKET_SIZE);
        ch.set(ch.d().connectedListenerFilters(), new String[0]);
        ch.set(ch.d().disconnectedListenerFilters(), new String[0]);
        ch.set(ch.d().osgi_ds_satisfying_condition_target(), "(" + CONDITION_ID + "=" + conditionID + ")");
        ch.update();

        // Register a unique condition service to activate the messaging client in Passive Mode
        mqttMessagingCondition = OSGi.register(Condition.class, INSTANCE, Map.of(CONDITION_ID, conditionID))
                .run(bundleContext);

        final long effectiveTimeoutMs = connection.timeout() <= 0 ? DEFAULT_MQTT_TIMEOUT_MS : connection.timeout();
        final long deadlineNanos      = System.nanoTime() + MILLISECONDS.toNanos(effectiveTimeoutMs);
        try {
            final var  mqttClient  = waitForMqttClient(bundleContext, effectiveTimeoutMs);
            final long remainingMs = Math.max(1L, MILLISECONDS.convert(deadlineNanos - System.nanoTime(), NANOSECONDS));
            connectMqttClient(mqttClient, connection, resolvedPassword, remainingMs);

            final var executor = newFixedThreadPool("fx-supervisor-mqtt-");
            remoteRPC = new MqttRPC<>(bundleContext, agent, supervisor, connection.subTopic(), connection.pubTopic(),
                                      executor);
            this.setRemoteRPC(remoteRPC, agent);
            remoteRPC.open();
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            closeRemoteRPC();
            disconnectMqtt();
            throw e;
        } catch (final Exception e) {
            closeRemoteRPC();
            disconnectMqtt();
            throw e;
        }
    }

    protected String resolveMqttPassword(final MqttConnection connection) throws ConnectException,
                                                                                  InterruptedException {
        if (Strings.isNullOrEmpty(connection.username())) {
            return null;
        }
        if (!Strings.isNullOrEmpty(connection.password())) {
            return connection.password();
        }
        if (!Strings.isNullOrEmpty(connection.tokenConfig())) {
            try {
                final var tokenConfig = TokenProvider.parseJson(connection.tokenConfig(), TokenConfigDTO.class);
                if (tokenConfig == null) {
                    throw new ConnectException("OAuth token configuration is empty or invalid");
                }
                if (tokenConfig.clientId == null) {
                    tokenConfig.clientId = connection.clientId();
                }
                return new TokenProvider(tokenConfig).get();
            } catch (final ConnectException e) {
                throw e;
            } catch (final Exception e) {
                if (e.getCause() instanceof InterruptedException ie) {
                    throw ie;
                }
                throw new ConnectException("OAuth token acquisition failed: " + e.getMessage());
            }
        }
        return null;
    }

    protected MqttClient waitForMqttClient(final BundleContext context, final long timeoutMs) throws Exception {
        final var tracker = new ServiceTracker<MqttClient, MqttClient>(context, MqttClient.class, null);
        tracker.open();
        try {
            final var client = tracker.waitForService(timeoutMs);
            if (client == null) {
                throw new ConnectException("MQTT client service is not available in the OSGi runtime");
            }
            return client;
        } finally {
            tracker.close();
        }
    }

    protected void connectMqttClient(final MqttClient mqttClient,
                                     final MqttConnection connection,
                                     final String resolvedPassword,
                                     final long timeoutMs) throws Exception {
        final boolean hasCredentials = !Strings.isNullOrEmpty(connection.username())
                && !Strings.isNullOrEmpty(resolvedPassword);
        final byte[] passwordBytes = hasCredentials ? resolvedPassword.getBytes(UTF_8) : null;

        CompletableFuture<Void> connectFuture = null;
        try {
            connectFuture = hasCredentials ? mqttClient.connect(connection.username(), passwordBytes)
                    : mqttClient.connect();
            connectFuture.get(timeoutMs, MILLISECONDS);
        } catch (final InterruptedException e) {
            throw e;
        } catch (final ExecutionException e) {
            final var cause   = e.getCause() != null ? e.getCause() : e;
            final var message = appendDisconnectReason(
                    cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName(), mqttClient);
            throw new ConnectException("MQTT connection failed: " + message
                    + " (check broker address, credentials, and network)");
        } catch (final TimeoutException _) {
            final var reason = safeLastDisconnectReason(mqttClient);
            final var suffix = reason != null ? " [reason: " + reason + "]" : "";
            throw new ConnectException("MQTT connection timed out after " + timeoutMs + " ms: Unable to reach "
                    + connection.server() + ":" + connection.port() + suffix);
        } catch (final Exception e) {
            final var message = appendDisconnectReason(
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(), mqttClient);
            throw new ConnectException("MQTT connection failed: " + message
                    + " (check broker address, credentials, and network)");
        } finally {
            if (passwordBytes != null && (connectFuture == null || connectFuture.isDone())) {
                Arrays.fill(passwordBytes, (byte) 0);
            }
        }
    }

    protected String getLastMqttDisconnectReason() {
        if (bundleContext == null) {
            return null;
        }
        try {
            final ServiceReference<MqttClient> ref = bundleContext.getServiceReference(MqttClient.class);
            if (ref != null) {
                final var client = bundleContext.getService(ref);
                try {
                    return safeLastDisconnectReason(client);
                } finally {
                    bundleContext.ungetService(ref);
                }
            }
        } catch (final Exception _) {
            // ignore invalid BundleContext or service lookup errors
        }
        return null;
    }

    private static String appendDisconnectReason(final String baseMessage, final MqttClient mqttClient) {
        final var reason = safeLastDisconnectReason(mqttClient);
        if (reason == null || baseMessage.contains(reason)) {
            return baseMessage;
        }
        return baseMessage + " [reason: " + reason + "]";
    }

    private static String safeLastDisconnectReason(final MqttClient mqttClient) {
        if (mqttClient == null) {
            return null;
        }
        try {
            final var reason = mqttClient.getLastDisconnectReason();
            return Strings.isNullOrEmpty(reason) ? null : reason;
        } catch (final Exception _) {
            return null;
        }
    }

    protected void disconnectMqtt() {
        final var condition = mqttMessagingCondition;
        mqttMessagingCondition = null;
        if (condition == null) {
            return;
        }
        if (bundleContext != null) {
            try {
                final ServiceReference<MqttClient> ref = bundleContext.getServiceReference(MqttClient.class);
                if (ref != null) {
                    final var client = bundleContext.getService(ref);
                    try {
                        if (client != null && client.isConnected()) {
                            client.disconnect().get(DEFAULT_MQTT_TIMEOUT_MS, MILLISECONDS);
                        }
                    } catch (final InterruptedException _) {
                        Thread.currentThread().interrupt();
                    } finally {
                        bundleContext.ungetService(ref);
                    }
                }
            } catch (final Exception _) {
                // ignore disconnect or invalid BundleContext errors during teardown
            }
        }
        try {
            condition.close();
        } catch (final Exception _) {
            // ignore condition close errors during teardown
        }
    }

    @SuppressWarnings("unchecked")
    private void setRemoteRPC(final RemoteRPC<S, A> rpc, final Class<A> agentClass) {
        rawAgent  = rpc.getRemote();
        remoteRPC = rpc;

        // Wrap agent with RpcTrackingProxy if tracker is available
        if (rpcProgressTracker != null) {
            agent = (A) Proxy.newProxyInstance(agentClass.getClassLoader(), new Class<?>[] { agentClass },
                    new RpcTrackingProxy(rawAgent, rpcProgressTracker));
        } else {
            agent = rawAgent;
        }
    }

    public A getAgent() {
        return agent;
    }

    /**
     * Returns the raw unwrapped agent for internal use.
     * Use this when you need to bypass RPC tracking.
     */
    protected A getRawAgent() {
        return rawAgent;
    }

    public boolean isOpen() {
        return remoteRPC != null && remoteRPC.isOpen();
    }

    protected void closeRemoteRPC() {
        final var rpc = remoteRPC;
        remoteRPC = null;
        agent     = null;
        rawAgent  = null;
        if (rpc != null) {
            try {
                rpc.close();
            } catch (final Exception _) {
                // ignore errors during teardown
            }
        }
    }

    private void clearSSLProperties() {
        System.clearProperty("javax.net.ssl.trustStore");
        System.clearProperty("javax.net.ssl.trustStorePassword");
        System.clearProperty("javax.net.ssl.trustStoreType");
    }

    public static ExecutorService newFixedThreadPool(final String namingPattern) {
        final var threadFactory = Thread.ofVirtual().name(namingPattern, 0).factory();
        return Executors.newThreadPerTaskExecutor(threadFactory);
    }

}
