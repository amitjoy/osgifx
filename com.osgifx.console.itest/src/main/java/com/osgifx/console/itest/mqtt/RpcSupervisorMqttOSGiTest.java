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
package com.osgifx.console.itest.mqtt;

import static com.osgifx.console.itest.mqtt.MqttTestSupport.awaitConsumerConnected;
import static com.osgifx.console.itest.mqtt.MqttTestSupport.emptyMessage;
import static com.osgifx.console.itest.mqtt.MqttTestSupport.registerMqttReadyCondition;
import static com.osgifx.console.supervisor.Supervisor.AGENT_DISCONNECTED_EVENT_TOPIC;
import static com.osgifx.console.supervisor.Supervisor.RpcType.MQTT_RPC;
import static com.osgifx.console.supervisor.factory.SupervisorFactory.SupervisorType.REMOTE_RPC;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.osgi.service.condition.Condition.CONDITION_ID;

import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.condition.Condition;
import org.osgi.service.event.EventConstants;
import org.osgi.service.event.EventHandler;
import org.osgi.service.messaging.Message;
import org.osgi.service.messaging.MessageContext;
import org.osgi.service.messaging.MessageSubscription;
import org.osgi.test.common.annotation.InjectBundleContext;
import org.osgi.test.common.annotation.InjectService;
import org.osgi.test.common.service.ServiceAware;
import org.osgi.test.junit5.cm.ConfigurationExtension;
import org.osgi.test.junit5.context.BundleContextExtension;
import org.osgi.test.junit5.service.ServiceExtension;
import org.osgi.util.pushstream.PushStream;
import org.osgi.util.pushstream.PushStreamProvider;
import org.osgi.util.pushstream.SimplePushEventSource;

import com.osgifx.console.itest.mqtt.MqttTestSupport.FakeMqttClient;
import com.osgifx.console.supervisor.MqttConnection;
import com.osgifx.console.supervisor.Supervisor;
import com.osgifx.console.supervisor.factory.SupervisorFactory;
import com.sun.net.httpserver.HttpServer;

import in.bytehue.messaging.mqtt5.api.MqttClient;
import in.bytehue.messaging.mqtt5.api.MqttMessageConstants;

@ExtendWith({ BundleContextExtension.class, ServiceExtension.class, ConfigurationExtension.class })
public class RpcSupervisorMqttOSGiTest {

    @InjectBundleContext
    BundleContext bc;

    @InjectService(timeout = 5_000)
    ConfigurationAdmin cm;

    @InjectService(timeout = 5_000)
    SupervisorFactory factory;

    @InjectService(cardinality = 0)
    ServiceAware<Supervisor> supervisorAware;

    @AfterEach
    public void tearDown() throws Exception {
        factory.removeSupervisor(REMOTE_RPC);
        final long deadline = System.currentTimeMillis() + 5_000L;
        while (!supervisorAware.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        final Configuration cfg = cm.getConfiguration(MqttMessageConstants.ConfigurationPid.CLIENT, "?");
        if (cfg != null && cfg.getProperties() != null) {
            cfg.delete();
        }
    }

    @Test
    public void passiveModeConnectScrubsConfigAdminSecretsPassesCredentialsInMemoryAndCleansUpLwtAndDeactivate() throws Exception {
        final Configuration staleCfg   = cm.getConfiguration(MqttMessageConstants.ConfigurationPid.CLIENT, "?");
        final var           staleProps = new Hashtable<String, Object>();
        staleProps.put("automaticReconnect", Boolean.TRUE);
        staleProps.put("simpleAuth", Boolean.TRUE);
        staleProps.put("username", "stale-user");
        staleProps.put("password", "stale-secret");
        staleCfg.update(staleProps);

        final PushStreamProvider                              psp           = new PushStreamProvider();
        final AtomicReference<SimplePushEventSource<Message>> lwtSource     = new AtomicReference<>();
        final AtomicInteger                                   lwtCloseCount = new AtomicInteger();

        bc.registerService(MessageSubscription.class, new MessageSubscription() {
            @Override
            public PushStream<Message> subscribe(final String channel) {
                final SimplePushEventSource<Message> src    = psp.createSimpleEventSource(Message.class);
                final PushStream<Message>            stream = psp.createStream(src);
                stream.onClose(() -> {
                    lwtCloseCount.incrementAndGet();
                    src.close();
                });
                if ("osgifx/agent/lwt".equals(channel)) {
                    lwtSource.set(src);
                }
                return stream;
            }

            @Override
            public PushStream<Message> subscribe(final MessageContext context) {
                return subscribe(context.getChannel());
            }
        }, null);

        final FakeMqttClient mqttClient = new FakeMqttClient();
        bc.registerService(MqttClient.class, mqttClient, null);

        final CountDownLatch disconnectedLatch = new CountDownLatch(1);
        registerDisconnectedListener(disconnectedLatch);

        factory.createSupervisor(REMOTE_RPC);
        final Supervisor supervisor = supervisorAware.waitForService(5_000);
        assertNotNull(supervisor);

        final MqttConnection connection = MqttConnection.builder()
                .clientId("osgifx-supervisor-01")
                .server("broker.internal")
                .port(1884)
                .timeout(5_000)
                .username("edge-admin")
                .password("s3cr3t-pass")
                .pubTopic("osgifx/agent/in")
                .subTopic("osgifx/supervisor/in")
                .lwtTopic("osgifx/agent/lwt")
                .build();

        supervisor.connect(connection);
        assertEquals(MQTT_RPC, supervisor.getType());

        // 1. Verify ConfigurationAdmin schema alignment & zero persisted credentials (#995, #997)
        final Dictionary<String, Object> props = cm
                .getConfiguration(MqttMessageConstants.ConfigurationPid.CLIENT, "?").getProperties();
        assertNotNull(props);
        assertNull(props.get("automaticReconnect"), "Legacy automaticReconnect key should be removed");
        assertEquals(Boolean.FALSE, props.get("activeMode"));
        assertEquals(Boolean.FALSE, props.get("automaticReconnectWithDefaultConfig"));
        assertEquals(Boolean.FALSE, props.get("useSessionExpiry"));
        assertEquals(Integer.valueOf(0), props.get("sessionExpiryInterval"));
        assertEquals(Integer.valueOf(60), props.get("keepAliveInterval"));
        assertEquals(Boolean.FALSE, props.get("simpleAuth"));
        assertEquals("", props.get("username"));
        assertEquals("", props.get("password"));

        // 2. Verify credentials supplied in memory via MqttClient.connect(username, byte[]) and zeroed in finally
        assertEquals("edge-admin", mqttClient.capturedUsername.get());
        assertEquals("s3cr3t-pass", mqttClient.capturedPasswordString.get());
        assertArrayEquals(new byte["s3cr3t-pass".length()], mqttClient.rawPasswordBuffers.get(0),
                "Temporary password byte[] buffer must be zeroed out once connect() settles");
        assertTrue(mqttClient.isConnected());
        assertEquals(1, countMqttMessagingConditions());

        // 3. Emit LWT message and verify EventAdmin posts AGENT_DISCONNECTED_EVENT_TOPIC
        assertNotNull(lwtSource.get());
        awaitConsumerConnected(lwtSource.get());
        lwtSource.get().publish(emptyMessage("osgifx/agent/lwt"));
        assertTrue(disconnectedLatch.await(5, TimeUnit.SECONDS),
                "LWT message should trigger AGENT_DISCONNECTED_EVENT_TOPIC");

        // 4. Disconnect and remove supervisor (triggering SCR deactivate() cleanly without NPE)
        supervisor.disconnect();
        assertTrue(lwtCloseCount.get() >= 1, "LWT PushStream must be closed on disconnect");
        assertEquals(1, mqttClient.disconnectCalls.get());
        assertFalse(mqttClient.isConnected());
        assertEquals(0, countMqttMessagingConditions(),
                "Per-connection mqtt-messaging Condition must be unregistered on disconnect");

        factory.removeSupervisor(REMOTE_RPC);
        final long deadline = System.currentTimeMillis() + 5_000L;
        while (!supervisorAware.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue(supervisorAware.isEmpty());
    }

    @Test
    public void oauthTokenConfigFetchesBearerTokenInMemoryWithoutPersistingSecretInConfigAdmin() throws Exception {
        final HttpServer oauthServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        oauthServer.createContext("/oauth/token", exchange -> {
            final byte[] body = "{\"access_token\":\"bearer-jwt-997\",\"expires_in\":3600}".getBytes(UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        oauthServer.start();
        try {
            final FakeMqttClient mqttClient = new FakeMqttClient();
            bc.registerService(MqttClient.class, mqttClient, null);

            factory.createSupervisor(REMOTE_RPC);
            final Supervisor supervisor = supervisorAware.waitForService(5_000);
            assertNotNull(supervisor);

            final int    oauthPort   = oauthServer.getAddress().getPort();
            final String tokenConfig = String.format(
                    "{\"authServerURL\":\"http://127.0.0.1:%d/oauth/token\",\"clientSecret\":\"sec\",\"scope\":\"mqtt\",\"audience\":\"osgifx\"}",
                    oauthPort);

            final MqttConnection connection = MqttConnection.builder()
                    .clientId("oauth-client-01")
                    .server("localhost")
                    .port(1883)
                    .timeout(5_000)
                    .username("oauth-user")
                    .password(null)
                    .tokenConfig(tokenConfig)
                    .pubTopic("agent/in")
                    .subTopic("supervisor/in")
                    .lwtTopic(null)
                    .build();

            supervisor.connect(connection);
            try {
                assertEquals("oauth-user", mqttClient.capturedUsername.get());
                assertEquals("bearer-jwt-997", mqttClient.capturedPasswordString.get());

                final var props = cm.getConfiguration(MqttMessageConstants.ConfigurationPid.CLIENT, "?").getProperties();
                assertEquals(Boolean.FALSE, props.get("simpleAuth"));
                assertEquals("", props.get("password"));
            } finally {
                supervisor.disconnect();
            }
        } finally {
            oauthServer.stop(0);
        }
    }

    @Test
    public void connectionFailureSurfacesLastDisconnectReasonAndRollsBackCondition() throws Exception {
        final FakeMqttClient mqttClient = new FakeMqttClient();
        mqttClient.failConnectWith      = new RuntimeException("CONNACK failed");
        mqttClient.lastDisconnectReason = "NOT_AUTHORIZED: Bad user name or password";
        bc.registerService(MqttClient.class, mqttClient, null);

        factory.createSupervisor(REMOTE_RPC);
        final Supervisor supervisor = supervisorAware.waitForService(5_000);
        assertNotNull(supervisor);

        final MqttConnection connection = MqttConnection.builder()
                .clientId("failing-client")
                .server("broker.example.org")
                .port(8883)
                .timeout(5_000)
                .pubTopic("agent/in")
                .subTopic("supervisor/in")
                .build();

        final ConnectException ex = assertThrows(ConnectException.class, () -> supervisor.connect(connection));
        assertTrue(ex.getMessage().contains("CONNACK failed"));
        assertTrue(ex.getMessage().contains("NOT_AUTHORIZED: Bad user name or password"));
        assertEquals(0, countMqttMessagingConditions(),
                "Satisfying condition must be rolled back when broker connection fails");
    }

    @Test
    public void unexpectedMqttReadyUnbindCleansUpSessionAndPublishesDisconnectedEvent() throws Exception {
        final FakeMqttClient mqttClient = new FakeMqttClient();
        bc.registerService(MqttClient.class, mqttClient, null);

        final ServiceRegistration<Condition> readyReg = registerMqttReadyCondition(bc);

        final CountDownLatch disconnectedLatch = new CountDownLatch(1);
        registerDisconnectedListener(disconnectedLatch);

        factory.createSupervisor(REMOTE_RPC);
        final Supervisor supervisor = supervisorAware.waitForService(5_000);
        assertNotNull(supervisor);

        final MqttConnection connection = MqttConnection.builder()
                .clientId("drop-test-client")
                .server("localhost")
                .port(1883)
                .timeout(5_000)
                .pubTopic("agent/in")
                .subTopic("supervisor/in")
                .build();

        supervisor.connect(connection);
        assertEquals(1, countMqttMessagingConditions());

        // Simulate unexpected broker drop: mark client disconnected and unregister (osgi.condition.id=mqtt-ready)
        mqttClient.connected.set(false);
        mqttClient.lastDisconnectReason = "Server closed connection unexpectedly";
        readyReg.unregister();

        assertTrue(disconnectedLatch.await(5, TimeUnit.SECONDS),
                "Unbinding mqtt-ready during an active MQTT session must post AGENT_DISCONNECTED_EVENT_TOPIC");

        final long deadline = System.currentTimeMillis() + 5_000L;
        while (countMqttMessagingConditions() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertEquals(0, countMqttMessagingConditions());
    }

    private void registerDisconnectedListener(final CountDownLatch latch) {
        final Dictionary<String, Object> props = new Hashtable<>();
        props.put(EventConstants.EVENT_TOPIC, AGENT_DISCONNECTED_EVENT_TOPIC);
        bc.registerService(EventHandler.class, _ -> latch.countDown(), props);
    }

    private int countMqttMessagingConditions() throws Exception {
        final ServiceReference<?>[] refs = bc.getServiceReferences(
                Condition.class.getName(), "(" + CONDITION_ID + "=mqtt-messaging-*)");
        return refs == null ? 0 : refs.length;
    }
}
