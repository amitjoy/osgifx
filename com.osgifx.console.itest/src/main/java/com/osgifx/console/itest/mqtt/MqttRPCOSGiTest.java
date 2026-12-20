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
import static com.osgifx.console.itest.mqtt.MqttTestSupport.buildRealisticBundles;
import static com.osgifx.console.itest.mqtt.MqttTestSupport.registerMqttReadyCondition;
import static com.osgifx.console.itest.mqtt.MqttTestSupport.registerPrototypeBuilder;
import static com.osgifx.console.itest.mqtt.MqttTestSupport.wrapCancellable;
import static in.bytehue.messaging.mqtt5.api.MqttMessageConstants.Extension.MESSAGE_EXPIRY_INTERVAL;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.condition.Condition;
import org.osgi.service.messaging.Message;
import org.osgi.service.messaging.MessageContext;
import org.osgi.service.messaging.MessagePublisher;
import org.osgi.service.messaging.MessageSubscription;
import org.osgi.test.common.annotation.InjectBundleContext;
import org.osgi.test.junit5.context.BundleContextExtension;
import org.osgi.util.promise.Deferred;
import org.osgi.util.promise.TimeoutException;
import org.osgi.util.pushstream.PushStream;
import org.osgi.util.pushstream.PushStreamProvider;
import org.osgi.util.pushstream.SimplePushEventSource;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.Lz4Codec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;
import com.osgifx.console.agent.rpc.mqtt.MqttProvider;
import com.osgifx.console.agent.rpc.mqtt.MqttRPC;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Message;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Publisher;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Subscriber;
import com.osgifx.console.itest.mqtt.MqttTestSupport.FastResponseEncoder;
import com.osgifx.console.itest.mqtt.MqttTestSupport.InMemoryCustomMqttBus;
import com.osgifx.console.itest.mqtt.MqttTestSupport.StatefulMessageContextBuilder;

import in.bytehue.messaging.mqtt5.api.MqttRequestMultiplexer;

@ExtendWith(BundleContextExtension.class)
public class MqttRPCOSGiTest {

    public interface SampleAgentApi {
        boolean ping();

        String echo(String input, int repeat);

        void notifyAction(String tag);

        byte[] bundles();

        String failAlways();
    }

    public static class SampleAgentImpl implements SampleAgentApi {
        final List<String> notifications = new CopyOnWriteArrayList<>();
        byte[]             bundlePayload = new byte[0];

        @Override
        public boolean ping() {
            return true;
        }

        @Override
        public String echo(final String input, final int repeat) {
            return input.repeat(repeat);
        }

        @Override
        public void notifyAction(final String tag) {
            notifications.add(tag);
        }

        @Override
        public byte[] bundles() {
            return bundlePayload;
        }

        @Override
        public String failAlways() {
            throw new IllegalStateException("Simulated agent failure");
        }
    }

    @InjectBundleContext
    BundleContext bc;

    private ExecutorService clientExecutor;
    private ExecutorService serverExecutor;

    @BeforeEach
    public void setUp() {
        clientExecutor = Executors.newCachedThreadPool();
        serverExecutor = Executors.newCachedThreadPool();
    }

    @AfterEach
    public void tearDown() {
        clientExecutor.shutdownNow();
        serverExecutor.shutdownNow();
    }

    @Test
    public void osgiMessagingRequestIsolatesPrototypeBuildersAndSetsReplyToAndExpiry() throws Exception {
        final AtomicInteger checkedOut    = new AtomicInteger();
        final AtomicInteger returnedCount = new AtomicInteger();

        registerPrototypeBuilder(bc, checkedOut, returnedCount);

        final AtomicReference<Message>        capturedRequest     = new AtomicReference<>();
        final AtomicReference<MessageContext> capturedResponseCtx = new AtomicReference<>();
        final AtomicInteger                   checkedOutAtSend    = new AtomicInteger(-1);
        final AtomicInteger                   returnedAtSend      = new AtomicInteger(-1);

        final MqttRequestMultiplexer multiplexer = (request, responseCtx) -> {
            capturedRequest.set(request);
            capturedResponseCtx.set(responseCtx);
            checkedOutAtSend.set(checkedOut.get());
            returnedAtSend.set(returnedCount.get());

            final Deferred<Message> deferred = new Deferred<>();
            try {
                final FastResponseEncoder encoder = new FastResponseEncoder();
                final byte[]              encoded = encoder.encodeSuccess(Boolean.TRUE);
                final Message             reply   = new StatefulMessageContextBuilder()
                        .channel(responseCtx.getChannel())
                        .correlationId(request.getContext().getCorrelationId())
                        .content(ByteBuffer.wrap(encoded))
                        .buildMessage();
                deferred.resolve(reply);
            } catch (final Exception e) {
                deferred.fail(e);
            }
            return wrapCancellable(deferred.getPromise(), () -> false);
        };
        bc.registerService(MqttRequestMultiplexer.class, multiplexer, null);

        final MqttRPC<SampleAgentApi, SampleAgentApi> rpc = new MqttRPC<>(
                bc, SampleAgentApi.class, new SampleAgentImpl(), "osgifx/agent/in",
                "osgifx/supervisor/in", clientExecutor);
        rpc.open();
        try {
            // ServiceTracker.open() acquires 1 instance; the 2 withMessageContextBuilder() calls acquire & release 2 more
            assertEquals(1, checkedOut.get());
            assertEquals(0, returnedCount.get());

            assertTrue(rpc.getRemote().ping());

            assertEquals(3, checkedOutAtSend.get());
            assertEquals(2, returnedAtSend.get());

            final Message        req    = capturedRequest.get();
            final MessageContext resCtx = capturedResponseCtx.get();
            assertNotNull(req);
            assertNotNull(resCtx);

            assertEquals("osgifx/agent/in", req.getContext().getChannel());
            assertEquals("osgifx/agent/in/reply", req.getContext().getReplyToChannel());
            assertEquals("osgifx/agent/in/reply", resCtx.getChannel());
            assertNotNull(req.getContext().getCorrelationId());
            assertEquals(300L, req.getContext().getExtensions().get(MESSAGE_EXPIRY_INTERVAL));
        } finally {
            rpc.close();
        }
        assertEquals(checkedOut.get(), returnedCount.get(),
                "All prototype MessageContextBuilder instances must be released after MqttRPC.close()");
    }

    @Test
    public void osgiMessagingDynamicSubscriptionTracksMqttReadyConditionAndResubscribesOnReconnect() throws Exception {
        final PushStreamProvider                   psp                = new PushStreamProvider();
        final AtomicInteger                        subscribeCalls     = new AtomicInteger();
        final List<SimplePushEventSource<Message>> eventSources       = new CopyOnWriteArrayList<>();
        final List<AtomicInteger>                  streamCloseCounts  = new CopyOnWriteArrayList<>();
        final List<Message>                        publishedResponses = new CopyOnWriteArrayList<>();

        registerPrototypeBuilder(bc, new AtomicInteger(), new AtomicInteger());
        bc.registerService(MessagePublisher.class, new MessagePublisher() {
            @Override
            public void publish(final Message message) {
                publishedResponses.add(message);
            }

            @Override
            public void publish(final Message message, final String channel) {
                publishedResponses.add(message);
            }

            @Override
            public void publish(final Message message, final MessageContext context) {
                publishedResponses.add(message);
            }
        }, null);

        bc.registerService(MessageSubscription.class, new MessageSubscription() {
            @Override
            public PushStream<Message> subscribe(final String channel) {
                subscribeCalls.incrementAndGet();
                final SimplePushEventSource<Message> source     = psp.createSimpleEventSource(Message.class);
                final PushStream<Message>            stream     = psp.createStream(source);
                final AtomicInteger                  closeCount = new AtomicInteger();
                stream.onClose(() -> {
                    closeCount.incrementAndGet();
                    source.close();
                });
                eventSources.add(source);
                streamCloseCounts.add(closeCount);
                return stream;
            }

            @Override
            public PushStream<Message> subscribe(final MessageContext context) {
                return subscribe(context.getChannel());
            }
        }, null);

        final SampleAgentImpl                         serverImpl = new SampleAgentImpl();
        final MqttRPC<SampleAgentApi, SampleAgentApi> serverRpc  = new MqttRPC<>(
                bc, SampleAgentApi.class, serverImpl, "agent/out", "agent/in", serverExecutor);
        serverRpc.open();
        try {
            // Without (osgi.condition.id=mqtt-ready), MqttRPC must NOT subscribe prematurely (#996)
            assertEquals(0, subscribeCalls.get());

            final ServiceRegistration<Condition> readyReg1 = registerMqttReadyCondition(bc);
            assertEquals(1, subscribeCalls.get());
            assertEquals(1, eventSources.size());

            final byte[]  echoReqPayload = FastResponseEncoder.encodeRequest("echo", "OSGi", 2);
            final Message incomingReq    = new StatefulMessageContextBuilder()
                    .channel("agent/in")
                    .replyTo("agent/in/reply")
                    .correlationId("corr-101")
                    .content(ByteBuffer.wrap(echoReqPayload))
                    .buildMessage();
            awaitConsumerConnected(eventSources.get(0));
            eventSources.get(0).publish(incomingReq);

            final long deadline = System.currentTimeMillis() + 5_000L;
            while (publishedResponses.isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L);
            }
            assertEquals(1, publishedResponses.size());
            final Message response = publishedResponses.get(0);
            assertEquals("agent/in/reply", response.getContext().getChannel());
            assertEquals("corr-101", response.getContext().getCorrelationId());
            assertEquals(300L, response.getContext().getExtensions().get(MESSAGE_EXPIRY_INTERVAL));

            // Simulate broker disconnect -> mqtt-ready unregisters -> active PushStream closes
            readyReg1.unregister();
            assertTrue(streamCloseCounts.get(0).get() >= 1);

            // Simulate broker reconnect -> mqtt-ready re-registers -> MqttRPC re-subscribes cleanly
            final ServiceRegistration<Condition> readyReg2 = registerMqttReadyCondition(bc);
            assertEquals(2, subscribeCalls.get());
            assertEquals(0, streamCloseCounts.get(1).get());

            serverRpc.close();
            assertTrue(streamCloseCounts.get(1).get() >= 1);
            readyReg2.unregister();
        } finally {
            serverRpc.close();
        }
    }

    @Test
    public void osgiMessagingTimeoutInvokesCancellablePromiseCancel() {
        final AtomicBoolean cancelled = new AtomicBoolean(false);

        registerPrototypeBuilder(bc, new AtomicInteger(), new AtomicInteger());

        final MqttRequestMultiplexer multiplexer = (_, _) -> {
            final Deferred<Message> deferred = new Deferred<>();
            deferred.fail(new TimeoutException());
            return wrapCancellable(deferred.getPromise(), () -> {
                cancelled.set(true);
                return true;
            });
        };
        bc.registerService(MqttRequestMultiplexer.class, multiplexer, null);

        final MqttRPC<SampleAgentApi, SampleAgentApi> rpc = new MqttRPC<>(
                bc, SampleAgentApi.class, new SampleAgentImpl(), "agent/in", "supervisor/in", clientExecutor);
        rpc.open();
        try {
            assertThrows(RuntimeException.class, () -> rpc.getRemote().ping());
            assertTrue(cancelled.get(), "CancellablePromise.cancel() should be invoked on TimeoutException");
        } finally {
            rpc.close();
        }
    }

    @Test
    public void customTransportPerformsEndToEndBinaryAndLz4RpcWith320BundlesAndErrorPropagation() throws Exception {
        final InMemoryCustomMqttBus bus        = new InMemoryCustomMqttBus();
        final SampleAgentImpl       serverImpl = new SampleAgentImpl();

        final BinaryCodec      codec        = new BinaryCodec();
        final SnapshotDecoder  decoder      = new SnapshotDecoder(codec);
        final List<XBundleDTO> bundles320   = buildRealisticBundles(320);
        final byte[]           rawBinary    = codec.encode(bundles320);
        serverImpl.bundlePayload            = Lz4Codec.compressWithLength(rawBinary);

        assertTrue(serverImpl.bundlePayload.length < rawBinary.length / 5,
                "LZ4 compression should shrink 320-bundle BinaryCodec payload by >80%");

        bc.registerService(Mqtt5Publisher.class, bus.publisher(), null);
        bc.registerService(Mqtt5Subscriber.class, bus.subscriber(), null);

        final MqttRPC<SampleAgentApi, SampleAgentApi> serverRpc = new MqttRPC<>(
                bc, SampleAgentApi.class, serverImpl,
                "osgifx/supervisor/in", "osgifx/agent/in", serverExecutor, MqttProvider.CUSTOM);
        final MqttRPC<SampleAgentApi, SampleAgentApi> clientRpc = new MqttRPC<>(
                bc, SampleAgentApi.class, new SampleAgentImpl(),
                "osgifx/agent/in", "osgifx/supervisor/in", clientExecutor, MqttProvider.CUSTOM);

        serverRpc.open();
        clientRpc.open();
        bus.awaitSubscriberCount("osgifx/agent/in", 1);
        try {
            final SampleAgentApi remote = clientRpc.getRemote();

            assertTrue(remote.ping());
            remote.notifyAction("started");
            assertEquals(Collections.singletonList("started"), serverImpl.notifications);

            assertTrue(bus.publishedMessages.size() >= 4);
            final Mqtt5Message firstReq = bus.publishedMessages.get(0);
            assertEquals("osgifx/agent/in", firstReq.channel);
            assertEquals("osgifx/agent/in/reply", firstReq.responseTopic);
            assertNotNull(firstReq.correlationId);
            assertEquals(Long.valueOf(300L), firstReq.expiryInterval);

            final List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final int idx = i;
                futures.add(clientExecutor.submit((Callable<String>) () -> remote.echo("pkt-" + idx + "|", 40)));
            }
            for (int i = 0; i < 8; i++) {
                final String expected = serverImpl.echo("pkt-" + i + "|", 40);
                assertEquals(expected, futures.get(i).get(10, TimeUnit.SECONDS));
            }

            final byte[]           receivedSnapshot = remote.bundles();
            final List<XBundleDTO> decodedBundles   = decoder.decodeList(receivedSnapshot, XBundleDTO.class);
            assertArrayEquals(serverImpl.bundlePayload, receivedSnapshot);
            assertEquals(320, decodedBundles.size());
            assertEquals("org.example.iot.bundle.0", decodedBundles.get(0).symbolicName);
            assertEquals("org.example.iot.bundle.319", decodedBundles.get(319).symbolicName);

            final RuntimeException ex = assertThrows(RuntimeException.class, remote::failAlways);
            assertTrue(String.valueOf(ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage())
                    .contains("Simulated agent failure"));
        } finally {
            clientRpc.close();
            serverRpc.close();
        }
        assertTrue(bus.allStreamsClosed(), "All custom Mqtt5Subscriber PushStreams must be closed on shutdown");
    }
}
