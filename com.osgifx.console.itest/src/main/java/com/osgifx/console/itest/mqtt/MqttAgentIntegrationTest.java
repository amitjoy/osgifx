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

import static com.osgifx.console.itest.mqtt.MqttTestSupport.registerMqttReadyCondition;
import static com.osgifx.console.supervisor.factory.SupervisorFactory.SupervisorType.REMOTE_RPC;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.cm.Configuration;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.condition.Condition;
import org.osgi.test.common.annotation.InjectBundleContext;
import org.osgi.test.common.annotation.InjectService;
import org.osgi.test.common.service.ServiceAware;
import org.osgi.test.junit5.cm.ConfigurationExtension;
import org.osgi.test.junit5.context.BundleContextExtension;
import org.osgi.test.junit5.service.ServiceExtension;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XServiceDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;
import com.osgifx.console.agent.rpc.mqtt.MqttProvider;
import com.osgifx.console.agent.rpc.mqtt.MqttRPC;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Publisher;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Subscriber;
import com.osgifx.console.itest.mqtt.MqttTestSupport.FakeMqttClient;
import com.osgifx.console.itest.mqtt.MqttTestSupport.InMemoryCustomMqttBus;
import com.osgifx.console.itest.mqtt.MqttTestSupport.InMemoryOsgiMessagingBus;
import com.osgifx.console.supervisor.MqttConnection;
import com.osgifx.console.supervisor.Supervisor;
import com.osgifx.console.supervisor.factory.SupervisorFactory;

import in.bytehue.messaging.mqtt5.api.MqttClient;
import in.bytehue.messaging.mqtt5.api.MqttCommandExtension;
import in.bytehue.messaging.mqtt5.api.MqttMessageConstants;

@ExtendWith({ BundleContextExtension.class, ServiceExtension.class, ConfigurationExtension.class })
public class MqttAgentIntegrationTest {

    @InjectBundleContext
    BundleContext bc;

    @InjectService(timeout = 5_000)
    ConfigurationAdmin cm;

    @InjectService(timeout = 5_000)
    SupervisorFactory factory;

    @InjectService(cardinality = 0)
    ServiceAware<Supervisor> supervisorAware;

    @InjectService(filter = "(osgi.command.scope=osgifx)", timeout = 5_000)
    Object agentCommand;

    @InjectService(cardinality = 0)
    ServiceAware<MqttCommandExtension> mqttExtensionAware;

    @AfterEach
    public void tearDown() throws Exception {
        invokeStopMqtt();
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
    public void endToEndSupervisorToAgentOverOsgiMessagingReturnsLiveFrameworkSnapshotsAndRegistersCommandExtension() throws Exception {
        final InMemoryOsgiMessagingBus bus = new InMemoryOsgiMessagingBus();
        bus.register(bc);

        final AtomicReference<ServiceRegistration<Condition>> readyRef   = new AtomicReference<>();
        final FakeMqttClient                                  mqttClient = new FakeMqttClient();
        mqttClient.onConnectHook = () -> readyRef.set(registerMqttReadyCondition(bc));
        bc.registerService(MqttClient.class, mqttClient, null);

        // 1. Start the real com.osgifx.console.agent MQTT endpoint via its osgifx:startMqtt Gogo command
        assertTrue(mqttExtensionAware.isEmpty());
        invokeStartMqtt(Map.of(
                "pubTopic", "osgifx/supervisor/in",
                "subTopic", "osgifx/agent/in"));

        // Verify AgentCommand defaulted provider to osgi-messaging and registered MqttCommandExtension (#998)
        final MqttCommandExtension ext = mqttExtensionAware.waitForService(5_000);
        assertNotNull(ext);
        assertEquals("OSGi.fx Agent", ext.rowName());
        assertTrue(ext.rowValue().contains("provider=osgi-messaging"));
        assertTrue(ext.rowValue().contains("pub=osgifx/supervisor/in"));
        assertTrue(ext.rowValue().contains("sub=osgifx/agent/in"));

        // 2. Connect the real com.osgifx.console.supervisor to the agent over MQTT 5
        factory.createSupervisor(REMOTE_RPC);
        final Supervisor supervisor = supervisorAware.waitForService(5_000);
        assertNotNull(supervisor);

        final MqttConnection connection = MqttConnection.builder()
                .clientId("itest-supervisor")
                .server("localhost")
                .port(1883)
                .timeout(5_000)
                .username("itest-user")
                .password("itest-secret")
                .pubTopic("osgifx/supervisor/in")
                .subTopic("osgifx/agent/in")
                .build();

        supervisor.connect(connection);
        bus.awaitSubscriberConnected("osgifx/agent/in");

        try {
            final Agent agent = supervisor.getAgent();
            assertNotNull(agent);

            // 3. Fetch live compressed Equinox bundle and service snapshots from AgentServer -> Supervisor
            final SnapshotDecoder  decoder     = new SnapshotDecoder(new BinaryCodec());
            final byte[]           bundleBytes = agent.bundles();
            final List<XBundleDTO> liveBundles = decoder.decodeList(bundleBytes, XBundleDTO.class);

            assertFalse(liveBundles.isEmpty());
            assertTrue(liveBundles.stream().anyMatch(b -> "com.osgifx.console.agent".equals(b.symbolicName)));
            assertTrue(liveBundles.stream().anyMatch(b -> "com.osgifx.console.supervisor".equals(b.symbolicName)));
            assertTrue(liveBundles.stream().anyMatch(b -> "com.osgifx.console.itest".equals(b.symbolicName)));

            final byte[]            serviceBytes = agent.services();
            final List<XServiceDTO> liveServices = decoder.decodeList(serviceBytes, XServiceDTO.class);
            assertFalse(liveServices.isEmpty());
        } finally {
            supervisor.disconnect();
            final ServiceRegistration<Condition> reg = readyRef.getAndSet(null);
            if (reg != null) {
                reg.unregister();
            }
        }

        // 4. Stopping the MQTT agent unregisters MqttCommandExtension cleanly
        invokeStopMqtt();
        final long deadline = System.currentTimeMillis() + 5_000L;
        while (!mqttExtensionAware.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue(mqttExtensionAware.isEmpty(), "MqttCommandExtension must be unregistered on osgifx:stopMqtt");
    }

    @Test
    public void endToEndCustomMqttSpiProviderServesLiveAgentBundlesWithoutOsgiMessagingServices() throws Exception {
        final InMemoryCustomMqttBus bus = new InMemoryCustomMqttBus();
        bc.registerService(Mqtt5Publisher.class, bus.publisher(), null);
        bc.registerService(Mqtt5Subscriber.class, bus.subscriber(), null);

        // Start real com.osgifx.console.agent in 'custom' SPI mode (#998)
        invokeStartMqtt(Map.of(
                "provider", "custom",
                "pubTopic", "custom/supervisor/in",
                "subTopic", "custom/agent/in"));
        bus.awaitSubscriberCount("custom/agent/in", 1);

        final MqttCommandExtension ext = mqttExtensionAware.waitForService(5_000);
        assertNotNull(ext);
        assertTrue(ext.rowValue().contains("provider=custom"));

        final ExecutorService             exec      = Executors.newCachedThreadPool();
        final MqttRPC<Supervisor, Agent>  clientRpc = new MqttRPC<>(
                bc, Agent.class, null,
                "custom/agent/in", "custom/supervisor/in", exec, MqttProvider.CUSTOM);
        clientRpc.open();
        try {
            final SnapshotDecoder  decoder     = new SnapshotDecoder(new BinaryCodec());
            final byte[]           bundleBytes = clientRpc.getRemote().bundles();
            final List<XBundleDTO> liveBundles = decoder.decodeList(bundleBytes, XBundleDTO.class);

            assertFalse(liveBundles.isEmpty());
            assertTrue(liveBundles.stream().anyMatch(b -> "com.osgifx.console.agent".equals(b.symbolicName)));
        } finally {
            clientRpc.close();
            exec.shutdownNow();
        }
    }

    private void invokeStartMqtt(final Map<String, String> config) throws Exception {
        final Method m = agentCommand.getClass().getMethod("startMqtt", Map.class);
        m.invoke(agentCommand, config);
    }

    private void invokeStopMqtt() throws Exception {
        final Method m = agentCommand.getClass().getMethod("stopMqtt");
        m.invoke(agentCommand);
    }
}
