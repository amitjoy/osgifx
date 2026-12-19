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
package com.osgifx.console.agent.starter;

import static com.osgifx.console.agent.Agent.AGENT_MQTT_PROVIDER_CUSTOM_VALUE;
import static com.osgifx.console.agent.Agent.AGENT_MQTT_PROVIDER_DEFAULT_VALUE;
import static com.osgifx.console.agent.Agent.AGENT_MQTT_PROVIDER_KEY;
import static com.osgifx.console.agent.Agent.AGENT_MQTT_PUB_TOPIC_KEY;
import static com.osgifx.console.agent.Agent.AGENT_MQTT_SUB_TOPIC_KEY;
import static com.osgifx.console.agent.Agent.AGENT_SOCKET_PASSWORD_KEY;
import static com.osgifx.console.agent.Agent.AGENT_SOCKET_PORT_KEY;
import static com.osgifx.console.agent.provider.AgentServer.RpcType.MQTT_RPC;
import static com.osgifx.console.agent.provider.AgentServer.RpcType.SOCKET_RPC;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.osgi.framework.Constants.BUNDLE_ACTIVATOR;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;

import org.osgi.annotation.bundle.Header;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

import com.j256.simplelogging.FluentLogger;
import com.j256.simplelogging.LoggerFactory;
import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.di.module.DIModule;
import com.osgifx.console.agent.helper.AgentHelper;
import com.osgifx.console.agent.helper.ThreadFactoryBuilder;
import com.osgifx.console.agent.provider.AgentServer;
import com.osgifx.console.agent.provider.ClassloaderLeakDetector;
import com.osgifx.console.agent.provider.PackageWirings;
import com.osgifx.console.agent.redirector.RedirectOutput;
import com.osgifx.console.agent.rpc.RemoteRPC;
import com.osgifx.console.agent.rpc.mqtt.MqttProvider;
import com.osgifx.console.agent.rpc.mqtt.MqttRPC;
import com.osgifx.console.agent.rpc.socket.SocketRPC;
import com.osgifx.console.supervisor.Supervisor;

import aQute.lib.io.IO;

/**
 * The agent bundles uses an activator instead of DS to not constrain the target
 * environment in any way.
 */
@Header(name = BUNDLE_ACTIVATOR, value = "${@class}")
public final class Activator implements BundleActivator {

    private static final int    RPC_POOL_CORE_THREADS_SIZE          = 10;
    private static final int    RPC_POOL_MAX_THREADS_SIZE           = 20;
    private static final int    RPC_POOL_KEEP_ALIVE_TIME_IN_SECONDS = 60;
    private static final String RPC_POOL_THREAD_NAME_SUFFIX         = "-%d";
    private static final String RPC_POOL_THREAD_NAME_PREFIX         = "osgifx-agent";

    // @formatter:off
    private static final ThreadFactory THREAD_FACTORY = new ThreadFactoryBuilder()
                                                              .setThreadFactoryName(RPC_POOL_THREAD_NAME_PREFIX)
                                                              .setThreadNameFormat(RPC_POOL_THREAD_NAME_SUFFIX)
                                                              .setDaemon(true)
                                                              .build();
    // @formatter:on

    private DIModule                module;
    private ServerSocket            serverSocket;
    private final FluentLogger      logger = LoggerFactory.getFluentLogger(getClass());
    private final List<AgentServer> agents = new CopyOnWriteArrayList<>();

    private volatile boolean isSocketAgentRunning = false;
    private volatile boolean isMqttAgentRunning   = false;

    private ExecutorService socketAcceptExecutor;

    private ExecutorService              mqttExecutor;
    private RemoteRPC<Agent, Supervisor> mqttRpc;
    private AgentServer                  mqttAgentServer;
    private ServiceRegistration<?>       mqttCommandExtensionReg;

    @Override
    public void start(final BundleContext bundleContext) throws Exception {
        module = new DIModule(bundleContext);
        module.di().getInstance(ClassloaderLeakDetector.class).start();
        module.start(); // Start DIModule and ServiceTrackers unconditionally for fast connection times

        registerAgentCommand(bundleContext);

        if (isSocketConfigured(bundleContext)) {
            startSocketAgent();
        } else {
            logger.atInfo().msg("[OSGi.fx] Socket agent dormant. Awaiting 'osgifx:startSocket' or system properties.")
                    .log();
        }

        if (isMqttConfigured(bundleContext)) {
            startMqttAgent();
        } else {
            logger.atInfo().msg("[OSGi.fx] MQTT agent dormant. Awaiting 'osgifx:startMqtt' or system properties.")
                    .log();
        }
    }

    private void registerAgentCommand(final BundleContext bundleContext) {
        final Dictionary<String, Object> props = new Hashtable<>();
        props.put("osgi.command.scope", "osgifx");
        props.put("osgi.command.function",
                new String[] { "startSocket", "stopSocket", "startMqtt", "stopMqtt", "status" });
        bundleContext.registerService(Object.class.getName(), new AgentCommand(this, bundleContext), props);
    }

    private boolean isSocketConfigured(final BundleContext bundleContext) {
        final String port = AgentHelper.getProperty(AGENT_SOCKET_PORT_KEY, bundleContext);
        return port != null && !port.trim().isEmpty();
    }

    private boolean isMqttConfigured(final BundleContext bundleContext) {
        final String provider = AgentHelper.getProperty(AGENT_MQTT_PROVIDER_KEY, bundleContext);
        return provider != null && !provider.trim().isEmpty();
    }

    public synchronized void startSocketAgent() throws Exception {
        if (isSocketAgentRunning) {
            logger.atInfo().msg("[OSGi.fx] Socket agent is already running.").log();
            return;
        }

        final SocketContext socketContext = new SocketContext(module.di().getInstance(BundleContext.class));
        serverSocket = socketContext.getSocket();

        // @formatter:off
        socketAcceptExecutor = Executors.newSingleThreadExecutor(
                                                  new ThreadFactoryBuilder()
                                                                  .setThreadFactoryName("osgifx-socket-accept")
                                                                  .setDaemon(true)
                                                                  .build());
        // @formatter:on
        socketAcceptExecutor.execute(this::acceptConnections);
        isSocketAgentRunning = true;

        logger.atInfo().msg("[OSGi.fx] Socket agent configured").log();
        logger.atInfo().msg("[OSGi.fx] Host: {}").arg(socketContext.host()).log();
        logger.atInfo().msg("[OSGi.fx] Port: {}").arg(socketContext.port()).log();
    }

    public synchronized void stopSocketAgent() throws Exception {
        if (!isSocketAgentRunning) {
            return;
        }
        if (socketAcceptExecutor != null) {
            socketAcceptExecutor.shutdownNow();
        }
        IO.close(serverSocket);

        // Close all active socket agents so it actually disconnects
        agents.stream().filter(a -> a.getRpcType() == SOCKET_RPC).forEach(a -> {
            try {
                IO.close(a);
            } catch (Exception e) {
                logger.atDebug().msg("[OSGi.fx] Error closing socket agent server").throwable(e).log();
            }
        });
        agents.removeIf(a -> a.getRpcType() == SOCKET_RPC);

        isSocketAgentRunning = false;
        socketAcceptExecutor = null;
        logger.atInfo().msg("[OSGi.fx] Socket agent stopped").log();
    }

    public synchronized void startMqttAgent() throws Exception {
        if (isMqttAgentRunning) {
            logger.atInfo().msg("[OSGi.fx] MQTT agent is already running.").log();
            return;
        }

        final BundleContext bundleContext        = module.di().getInstance(BundleContext.class);
        final String        mqttProviderProperty = AgentHelper.getProperty(AGENT_MQTT_PROVIDER_KEY, bundleContext);
        if (mqttProviderProperty == null) {
            logger.atInfo().msg("[OSGi.fx] MQTT agent not configured").log();
            return;
        }
        final String pubTopic = AgentHelper.getProperty(AGENT_MQTT_PUB_TOPIC_KEY, bundleContext);
        final String subTopic = AgentHelper.getProperty(AGENT_MQTT_SUB_TOPIC_KEY, bundleContext);

        if (pubTopic == null || pubTopic.isEmpty() || subTopic == null || subTopic.isEmpty()) {
            logger.atWarn().msg("[OSGi.fx] MQTT agent topics not configured").log();
            return;
        }

        final PackageWirings packageWirings = module.di().getInstance(PackageWirings.class);
        final MqttProvider   mqttProvider;

        if (AGENT_MQTT_PROVIDER_DEFAULT_VALUE.equals(mqttProviderProperty)) {
            logger.atInfo().msg("[OSGi.fx] OSGi messaging provider configured for MQTT communication").log();

            if (!packageWirings.isMqttWired()) {
                logger.atWarn().msg("[OSGi.fx] OSGi messaging bundle for MQTT not installed").log();
                return;
            }
            mqttProvider = MqttProvider.OSGI_MESSAGING;
        } else if (AGENT_MQTT_PROVIDER_CUSTOM_VALUE.equals(mqttProviderProperty)) {
            logger.atInfo().msg("[OSGi.fx] Custom messaging provider configured for MQTT communication").log();

            if (!packageWirings.isPushStreamWired()) {
                logger.atWarn().msg("[OSGi.fx] OSGi PushStream bundle for custom MQTT provider not installed").log();
                return;
            }
            mqttProvider = MqttProvider.CUSTOM;
        } else {
            logger.atWarn().msg("[OSGi.fx] Unsupported MQTT provider '{}' (expected '{}' or '{}')")
                    .arg(mqttProviderProperty).arg(AGENT_MQTT_PROVIDER_DEFAULT_VALUE)
                    .arg(AGENT_MQTT_PROVIDER_CUSTOM_VALUE).log();
            return;
        }

        mqttAgentServer = new AgentServer(module.di(), MQTT_RPC);
        agents.add(mqttAgentServer);

        mqttExecutor = newFixedThreadPool();
        mqttRpc      = new MqttRPC<>(bundleContext, Supervisor.class, mqttAgentServer, pubTopic, subTopic, mqttExecutor,
                                     mqttProvider);

        mqttRpc.open();
        mqttAgentServer.setEndpoint(mqttRpc);

        if (packageWirings.isByteHueMqttWired()) {
            try {
                mqttCommandExtensionReg = MqttRuntimeExtensionFactory.register(
                        bundleContext, mqttProviderProperty, pubTopic, subTopic);
            } catch (final Exception e) {
                logger.atDebug().msg("[OSGi.fx] Error registering MqttCommandExtension").throwable(e).log();
            }
        }

        isMqttAgentRunning = true;
        logger.atInfo().msg("[OSGi.fx] MQTT agent configured").log();
        logger.atInfo().msg("[OSGi.fx] PUB Topic: {}").arg(pubTopic).log();
        logger.atInfo().msg("[OSGi.fx] SUB Topic: {}").arg(subTopic).log();
    }

    public synchronized void stopMqttAgent() throws Exception {
        if (!isMqttAgentRunning) {
            return;
        }
        if (mqttCommandExtensionReg != null) {
            try {
                mqttCommandExtensionReg.unregister();
            } catch (final Exception e) {
                logger.atDebug().msg("[OSGi.fx] Error unregistering MqttCommandExtension").throwable(e).log();
            }
            mqttCommandExtensionReg = null;
        }
        if (mqttRpc != null) {
            try {
                mqttRpc.close();
            } catch (Exception e) {
                logger.atWarn().msg("[OSGi.fx] Error closing MQTT RPC").throwable(e).log();
            }
            mqttRpc = null;
        }
        if (mqttExecutor != null) {
            mqttExecutor.shutdownNow();
            mqttExecutor = null;
        }
        // Close all active MQTT agents so it actually disconnects
        agents.stream().filter(a -> a.getRpcType() == MQTT_RPC).forEach(a -> {
            try {
                IO.close(a);
            } catch (Exception e) {
                logger.atDebug().msg("[OSGi.fx] Error closing MQTT agent server").throwable(e).log();
            }
        });
        agents.removeIf(a -> a.getRpcType() == MQTT_RPC);
        mqttAgentServer    = null;
        isMqttAgentRunning = false;
        logger.atInfo().msg("[OSGi.fx] MQTT agent stopped").log();
    }

    public boolean isSocketAgentRunning() {
        return isSocketAgentRunning;
    }

    public boolean isMqttAgentRunning() {
        return isMqttAgentRunning;
    }

    private void acceptConnections() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    final Socket socket = serverSocket.accept();
                    // timeout to get interrupts
                    socket.setSoTimeout(5000);

                    final BundleContext bundleContext = module.di().getInstance(BundleContext.class);
                    final String        password      = AgentHelper.getProperty(AGENT_SOCKET_PASSWORD_KEY,
                            bundleContext);

                    if (password != null && !password.trim().isEmpty()) {
                        try {
                            final DataInputStream  in               = new DataInputStream(socket.getInputStream());
                            final DataOutputStream out              = new DataOutputStream(socket.getOutputStream());
                            final String           receivedPassword = in.readUTF();

                            if (!password.equals(receivedPassword)) {
                                out.writeUTF("AUTH_FAILED");
                                out.flush();
                                logger.atWarn().msg("[OSGi.fx] Authentication failed from {}")
                                        .arg(socket.getInetAddress()).log();
                                IO.close(socket);
                                continue;
                            }
                            out.writeUTF("AUTH_OK");
                            out.flush();
                        } catch (Exception e) {
                            logger.atWarn().msg("[OSGi.fx] Authentication error from {}").arg(socket.getInetAddress())
                                    .throwable(e).log();
                            IO.close(socket);
                            continue;
                        }
                    }

                    socket.setSoTimeout(1000);

                    // create a new agent, and link it up.
                    final AgentServer agentServer = new AgentServer(module.di(), SOCKET_RPC);
                    agents.add(agentServer);

                    final ExecutorService              executor  = newFixedThreadPool();
                    final SocketRPC<Agent, Supervisor> socketRPC = new SocketRPC<Agent, Supervisor>(bundleContext,
                                                                                                    Supervisor.class,
                                                                                                    agentServer, socket,
                                                                                                    executor) {
                                                                     @Override
                                                                     public void close() throws IOException {
                                                                         agents.remove(agentServer);
                                                                         executor.shutdownNow();
                                                                         super.close();
                                                                     }
                                                                 };

                    try {
                        agentServer.setEndpoint(socketRPC);
                        socketRPC.run();
                    } finally {
                        executor.shutdownNow();
                        if (agents.remove(agentServer)) {
                            IO.close(agentServer);
                        }
                        IO.close(socket);
                    }
                } catch (final SocketException e) {
                    if (!Thread.currentThread().isInterrupted()) {
                        logger.atWarn().msg("[OSGi.fx] Accepting agent requests").throwable(e).log();
                    }
                } catch (final Exception e) {
                    logger.atWarn().msg("[OSGi.fx] Accepting agent requests").throwable(e).log();
                } catch (final Throwable t) {
                    logger.atError().throwable(t).log();
                }
            }
        } catch (final Throwable t) {
            logger.atError().throwable(t).log();
            throw t;
        } finally {
            IO.close(serverSocket);
        }
    }

    @Override
    public void stop(final BundleContext context) throws Exception {
        stopSocketAgent();
        stopMqttAgent();
        agents.forEach(IO::close);
        RedirectOutput.shutdownTimer();
        module.di().getInstance(ClassloaderLeakDetector.class).stop();
        module.stop();
    }

    public static ExecutorService newFixedThreadPool() {
        final ThreadPoolExecutor executor = new ThreadPoolExecutor(RPC_POOL_CORE_THREADS_SIZE,
                                                                   RPC_POOL_MAX_THREADS_SIZE,
                                                                   RPC_POOL_KEEP_ALIVE_TIME_IN_SECONDS, SECONDS,
                                                                   new LinkedBlockingQueue<>(), THREAD_FACTORY);
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

}
