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

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.osgi.service.condition.Condition.CONDITION_ID;

import java.io.DataOutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Dictionary;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.PrototypeServiceFactory;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.condition.Condition;
import org.osgi.service.messaging.Message;
import org.osgi.service.messaging.MessageContext;
import org.osgi.service.messaging.MessageContextBuilder;
import org.osgi.service.messaging.MessagePublisher;
import org.osgi.service.messaging.MessageSubscription;
import org.osgi.util.promise.Deferred;
import org.osgi.util.promise.Promise;
import org.osgi.util.pushstream.PushStream;
import org.osgi.util.pushstream.PushStreamProvider;
import org.osgi.util.pushstream.SimplePushEventSource;

import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XBundleInfoDTO;
import com.osgifx.console.agent.dto.XPackageDTO;
import com.osgifx.console.agent.dto.XPackageType;
import com.osgifx.console.agent.dto.XServiceInfoDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Message;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Publisher;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Subscriber;

import in.bytehue.messaging.mqtt5.api.CancellablePromise;
import in.bytehue.messaging.mqtt5.api.MqttClient;
import in.bytehue.messaging.mqtt5.api.MqttRequestMultiplexer;

final class MqttTestSupport {

    private MqttTestSupport() {
    }

    static ServiceRegistration<Condition> registerMqttReadyCondition(final BundleContext bc) {
        final Dictionary<String, Object> props = new Hashtable<>();
        props.put(CONDITION_ID, "mqtt-ready");
        return bc.registerService(Condition.class, Condition.INSTANCE, props);
    }

    static ServiceRegistration<MessageContextBuilder> registerPrototypeBuilder(final BundleContext bc,
                                                                               final AtomicInteger checkedOut,
                                                                               final AtomicInteger returned) {
        return bc.registerService(MessageContextBuilder.class, new PrototypeServiceFactory<MessageContextBuilder>() {
            @Override
            public MessageContextBuilder getService(final Bundle bundle,
                                                    final ServiceRegistration<MessageContextBuilder> registration) {
                checkedOut.incrementAndGet();
                return new StatefulMessageContextBuilder();
            }

            @Override
            public void ungetService(final Bundle bundle,
                                     final ServiceRegistration<MessageContextBuilder> registration,
                                     final MessageContextBuilder service) {
                returned.incrementAndGet();
            }
        }, null);
    }

    static void awaitConsumerConnected(final SimplePushEventSource<?> source) throws InterruptedException {
        final long deadline = System.currentTimeMillis() + 5_000L;
        while (!source.isConnected() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5L);
        }
    }

    @SuppressWarnings("unchecked")
    static CancellablePromise<Message> wrapCancellable(final Promise<Message> delegate,
                                                       final Supplier<Boolean> onCancel) {
        return (CancellablePromise<Message>) Proxy.newProxyInstance(
                CancellablePromise.class.getClassLoader(),
                new Class<?>[] { CancellablePromise.class },
                (_, method, args) -> {
                    if ("cancel".equals(method.getName())) {
                        return onCancel.get();
                    }
                    try {
                        return method.invoke(delegate, args);
                    } catch (final InvocationTargetException e) {
                        throw e.getTargetException();
                    }
                });
    }

    static Message emptyMessage(final String channel) {
        return new StatefulMessageContextBuilder().channel(channel).content(ByteBuffer.allocate(0)).buildMessage();
    }

    static List<XBundleDTO> buildRealisticBundles(final int count) {
        final List<XBundleDTO> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final XBundleDTO b = new XBundleDTO();
            b.id                     = i;
            b.symbolicName           = "org.example.iot.bundle." + i;
            b.version                = "2." + (i % 12) + "." + (i % 30) + ".v20261219";
            b.state                  = (i % 17 == 0) ? "RESOLVED" : "ACTIVE";
            b.location               = "reference:file:/opt/runtime/plugins/" + b.symbolicName + "_" + b.version
                    + ".jar";
            b.category               = "iot-gateway";
            b.vendor                 = "Eclipse Foundation / Edge Gateway";
            b.description            = "Managed IoT runtime service module #" + i + " providing telemetry and control";
            b.revisions              = 1;
            b.startLevel             = 10;
            b.frameworkStartLevel    = 20;
            b.lastModified           = 1_765_000_000_000L + (i * 1000L);
            b.startDurationInMillis  = 4L + (i % 45);
            b.isPersistentlyStarted  = true;
            b.isActivationPolicyUsed = (i % 5 == 0);

            final List<XPackageDTO> exports = new ArrayList<>();
            for (int p = 0; p < 3; p++) {
                final XPackageDTO pkg = new XPackageDTO();
                pkg.name    = "org.example.iot.bundle" + i + ".api.sub" + p;
                pkg.version = "2." + (i % 12) + ".0";
                pkg.type    = XPackageType.EXPORT;
                exports.add(pkg);
            }
            b.exportedPackages = exports;

            final List<XPackageDTO> imports = new ArrayList<>();
            for (int p = 0; p < 8; p++) {
                final XPackageDTO pkg = new XPackageDTO();
                pkg.name    = (p < 3) ? "org.osgi.framework" : "org.example.iot.shared.pkg" + ((i + p) % 40);
                pkg.version = "1." + (p % 5) + ".0";
                pkg.type    = XPackageType.IMPORT;
                imports.add(pkg);
            }
            b.importedPackages = imports;

            final XBundleInfoDTO provider = new XBundleInfoDTO();
            provider.id               = 0L;
            provider.symbolicName     = "org.eclipse.osgi";
            b.wiredBundlesAsProvider  = Collections.singletonList(provider);

            final XServiceInfoDTO regSvc = new XServiceInfoDTO();
            regSvc.id                   = 1000L + i;
            regSvc.objectClass          = "org.example.iot.bundle" + i + ".api.TelemetryService";
            b.registeredServices        = Collections.singletonList(regSvc);
            b.usedServices              = Collections.singletonList(regSvc);
            b.hostBundles               = Collections.emptyList();
            b.fragmentsAttached         = Collections.emptyList();
            b.wiredBundlesAsRequirer    = Collections.emptyList();

            final Map<String, String> headers = new LinkedHashMap<>();
            headers.put("Manifest-Version", "1.0");
            headers.put("Bundle-ManifestVersion", "2");
            headers.put("Bundle-SymbolicName", b.symbolicName);
            headers.put("Bundle-Version", b.version);
            headers.put("Bundle-Vendor", b.vendor);
            headers.put("Export-Package", exports.get(0).name + ";version=\"" + exports.get(0).version + "\"");
            headers.put("Import-Package",
                    "org.osgi.framework;version=\"[1.8,2)\",org.osgi.util.tracker;version=\"[1.5,2)\","
                            + "org.osgi.service.cm;version=\"[1.6,2)\";resolution:=optional");
            headers.put("Require-Capability", "osgi.ee;filter:=\"(&(osgi.ee=JavaSE)(version=1.8))\"");
            b.manifestHeaders = headers;

            list.add(b);
        }
        return list;
    }

    static final class FastResponseEncoder {
        private final BinaryCodec codec = new BinaryCodec();

        byte[] encodeSuccess(final Object value) throws Exception {
            final BinaryCodec.FastByteArrayOutputStream bout = new BinaryCodec.FastByteArrayOutputStream(128);
            final DataOutputStream                      out  = new DataOutputStream(bout);
            out.writeBoolean(false);
            codec.encode(value, out);
            out.flush();
            return bout.toByteArray();
        }

        static byte[] encodeRequest(final String methodName, final Object... args) throws Exception {
            final BinaryCodec                           codec = new BinaryCodec();
            final BinaryCodec.FastByteArrayOutputStream bout  = new BinaryCodec.FastByteArrayOutputStream(256);
            final DataOutputStream                      out   = new DataOutputStream(bout);
            out.writeUTF(methodName);
            out.writeShort(args.length);
            for (final Object arg : args) {
                final BinaryCodec.FastByteArrayOutputStream argBout = new BinaryCodec.FastByteArrayOutputStream(64);
                final DataOutputStream                      argOut  = new DataOutputStream(argBout);
                codec.encode(arg, argOut);
                argOut.flush();
                final byte[] bytes = argBout.toByteArray();
                out.writeInt(bytes.length);
                out.write(bytes);
            }
            out.flush();
            return bout.toByteArray();
        }
    }

    /**
     * Faithfully mirrors osgi-messaging's MessageContextBuilderProvider where one
     * prototype builder instance owns a single mutable MessageContext.
     */
    static final class StatefulMessageContextBuilder implements MessageContextBuilder {
        private final MutableMessageContext ctx     = new MutableMessageContext();
        private final MutableMessage        message = new MutableMessage(ctx);

        @Override
        public MessageContext buildContext() {
            return ctx;
        }

        @Override
        public Message buildMessage() {
            return message;
        }

        @Override
        public MessageContextBuilder withContext(final MessageContext context) {
            return this;
        }

        @Override
        public MessageContextBuilder content(final ByteBuffer byteBuffer) {
            message.payload = byteBuffer;
            return this;
        }

        @Override
        public <T> MessageContextBuilder content(final T object, final Function<T, ByteBuffer> contentMapper) {
            message.payload = contentMapper.apply(object);
            return this;
        }

        @Override
        public MessageContextBuilder replyTo(final String replyToAddress) {
            ctx.replyTo = replyToAddress;
            return this;
        }

        @Override
        public MessageContextBuilder correlationId(final String correlationId) {
            ctx.correlationId = correlationId;
            return this;
        }

        @Override
        public MessageContextBuilder contentEncoding(final String contentEncoding) {
            ctx.contentEncoding = contentEncoding;
            return this;
        }

        @Override
        public MessageContextBuilder contentType(final String contentType) {
            ctx.contentType = contentType;
            return this;
        }

        @Override
        public MessageContextBuilder channel(final String channelName, final String channelExtension) {
            ctx.channel = channelName;
            return this;
        }

        @Override
        public MessageContextBuilder channel(final String channelName) {
            ctx.channel = channelName;
            return this;
        }

        @Override
        public MessageContextBuilder extensionEntry(final String key, final Object value) {
            ctx.extensions.put(key, value);
            return this;
        }

        @Override
        public MessageContextBuilder extensions(final Map<String, Object> extensions) {
            ctx.extensions.putAll(extensions);
            return this;
        }
    }

    private static final class MutableMessageContext implements MessageContext {
        String                    channel;
        String                    contentType;
        String                    contentEncoding;
        String                    correlationId;
        String                    replyTo;
        final Map<String, Object> extensions = new HashMap<>();

        @Override
        public String getChannel() {
            return channel;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public String getContentEncoding() {
            return contentEncoding;
        }

        @Override
        public String getCorrelationId() {
            return correlationId;
        }

        @Override
        public String getReplyToChannel() {
            return replyTo;
        }

        @Override
        public Map<String, Object> getExtensions() {
            return extensions;
        }
    }

    private static final class MutableMessage implements Message {
        final MessageContext ctx;
        ByteBuffer           payload = ByteBuffer.allocate(0);

        MutableMessage(final MessageContext ctx) {
            this.ctx = ctx;
        }

        @Override
        public ByteBuffer payload() {
            return payload;
        }

        @Override
        public MessageContext getContext() {
            return ctx;
        }
    }

    /**
     * In-OSGi loopback bus implementing OSGi Messaging + ByteHue MqttRequestMultiplexer
     * for brokerless end-to-end Supervisor <-> Agent RPC integration tests.
     */
    static final class InMemoryOsgiMessagingBus {
        final PushStreamProvider                                 psp             = new PushStreamProvider();
        final Map<String, List<SimplePushEventSource<Message>>>  channelSources  = new ConcurrentHashMap<>();
        final Map<String, Deferred<Message>>                     pendingRequests = new ConcurrentHashMap<>();
        final List<Message>                                      published       = new CopyOnWriteArrayList<>();

        void register(final BundleContext bc) {
            registerPrototypeBuilder(bc, new AtomicInteger(), new AtomicInteger());
            bc.registerService(MessagePublisher.class, new MessagePublisher() {
                @Override
                public void publish(final Message message) {
                    deliver(message, message.getContext().getChannel());
                }

                @Override
                public void publish(final Message message, final String channel) {
                    deliver(message, channel);
                }

                @Override
                public void publish(final Message message, final MessageContext context) {
                    deliver(message, context.getChannel());
                }
            }, null);

            bc.registerService(MessageSubscription.class, new MessageSubscription() {
                @Override
                public PushStream<Message> subscribe(final String channel) {
                    final SimplePushEventSource<Message> src    = psp.createSimpleEventSource(Message.class);
                    final PushStream<Message>            stream = psp.createStream(src);
                    stream.onClose(() -> {
                        final List<SimplePushEventSource<Message>> list = channelSources.get(channel);
                        if (list != null) {
                            list.remove(src);
                        }
                        src.close();
                    });
                    channelSources.computeIfAbsent(channel, _ -> new CopyOnWriteArrayList<>()).add(src);
                    return stream;
                }

                @Override
                public PushStream<Message> subscribe(final MessageContext context) {
                    return subscribe(context.getChannel());
                }
            }, null);

            bc.registerService(MqttRequestMultiplexer.class, (request, _) -> {
                final String            corrId   = request.getContext().getCorrelationId();
                final Deferred<Message> deferred = new Deferred<>();
                pendingRequests.put(corrId, deferred);
                deliver(request, request.getContext().getChannel());
                return wrapCancellable(deferred.getPromise(), () -> pendingRequests.remove(corrId) != null);
            }, null);
        }

        private void deliver(final Message message, final String targetChannel) {
            final byte[] bytes;
            final var    buf = message.payload();
            if (buf != null) {
                final ByteBuffer dup = buf.duplicate();
                bytes = new byte[dup.remaining()];
                dup.get(bytes);
            } else {
                bytes = new byte[0];
            }
            final Message copy = new StatefulMessageContextBuilder()
                    .channel(targetChannel)
                    .replyTo(message.getContext().getReplyToChannel())
                    .correlationId(message.getContext().getCorrelationId())
                    .extensions(message.getContext().getExtensions())
                    .content(ByteBuffer.wrap(bytes))
                    .buildMessage();
            published.add(copy);

            final String corrId = copy.getContext().getCorrelationId();
            if (corrId != null && targetChannel != null && targetChannel.endsWith("/reply")) {
                final Deferred<Message> waiting = pendingRequests.remove(corrId);
                if (waiting != null) {
                    waiting.resolve(copy);
                    return;
                }
            }

            final List<SimplePushEventSource<Message>> sources = channelSources.get(targetChannel);
            if (sources != null) {
                for (final SimplePushEventSource<Message> src : sources) {
                    try {
                        awaitConsumerConnected(src);
                        final Message subscriberCopy = new StatefulMessageContextBuilder()
                                .channel(targetChannel)
                                .replyTo(copy.getContext().getReplyToChannel())
                                .correlationId(corrId)
                                .extensions(copy.getContext().getExtensions())
                                .content(ByteBuffer.wrap(bytes.clone()))
                                .buildMessage();
                        src.publish(subscriberCopy);
                    } catch (final InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        }

        void awaitSubscriberConnected(final String channel) throws InterruptedException {
            final long deadline = System.currentTimeMillis() + 5_000L;
            while (System.currentTimeMillis() < deadline) {
                final List<SimplePushEventSource<Message>> list = channelSources.get(channel);
                if (list != null && !list.isEmpty() && list.get(0).isConnected()) {
                    return;
                }
                Thread.sleep(5L);
            }
        }
    }

    static final class InMemoryCustomMqttBus {
        final PushStreamProvider                                     psp               = new PushStreamProvider();
        final List<Mqtt5Message>                                     publishedMessages = new CopyOnWriteArrayList<>();
        final Map<String, List<SimplePushEventSource<Mqtt5Message>>> topicSources      = new ConcurrentHashMap<>();
        final List<AtomicInteger>                                    closeCounts       = new CopyOnWriteArrayList<>();

        Mqtt5Publisher publisher() {
            return message -> {
                final Mqtt5Message copy = new Mqtt5Message();
                copy.channel        = message.channel;
                copy.responseTopic  = message.responseTopic;
                copy.correlationId  = message.correlationId;
                copy.expiryInterval = message.expiryInterval;
                final byte[] rawBytes;
                if (message.payload != null) {
                    final ByteBuffer dup = message.payload.duplicate();
                    rawBytes     = new byte[dup.remaining()];
                    dup.get(rawBytes);
                    copy.payload = ByteBuffer.wrap(rawBytes);
                } else {
                    rawBytes = null;
                }
                publishedMessages.add(copy);

                final List<SimplePushEventSource<Mqtt5Message>> sources = topicSources.get(copy.channel);
                if (sources != null) {
                    for (final SimplePushEventSource<Mqtt5Message> source : sources) {
                        try {
                            awaitConsumerConnected(source);
                            final Mqtt5Message delivered = new Mqtt5Message();
                            delivered.channel        = copy.channel;
                            delivered.responseTopic  = copy.responseTopic;
                            delivered.correlationId  = copy.correlationId;
                            delivered.expiryInterval = copy.expiryInterval;
                            delivered.payload        = rawBytes != null ? ByteBuffer.wrap(rawBytes.clone()) : null;
                            source.publish(delivered);
                        } catch (final Exception e) {
                            throw new RuntimeException(e);
                        }
                    }
                }
            };
        }

        Mqtt5Subscriber subscriber() {
            return topic -> {
                final SimplePushEventSource<Mqtt5Message> source     = psp.createSimpleEventSource(Mqtt5Message.class);
                final PushStream<Mqtt5Message>            stream     = psp.createStream(source);
                final AtomicInteger                       closeCount = new AtomicInteger();
                stream.onClose(() -> {
                    closeCount.incrementAndGet();
                    final List<SimplePushEventSource<Mqtt5Message>> list = topicSources.get(topic);
                    if (list != null) {
                        list.remove(source);
                    }
                    source.close();
                });
                closeCounts.add(closeCount);
                topicSources.computeIfAbsent(topic, _ -> new CopyOnWriteArrayList<>()).add(source);
                return stream;
            };
        }

        void awaitSubscriberCount(final String topic, final int minCount) throws InterruptedException {
            final long deadline = System.currentTimeMillis() + 5_000L;
            while (System.currentTimeMillis() < deadline) {
                final List<SimplePushEventSource<Mqtt5Message>> list = topicSources.get(topic);
                if (list != null && list.size() >= minCount && list.get(0).isConnected()) {
                    return;
                }
                Thread.sleep(5L);
            }
        }

        boolean allStreamsClosed() {
            for (final AtomicInteger count : closeCounts) {
                if (count.get() < 1) {
                    return false;
                }
            }
            return true;
        }
    }

    static final class FakeMqttClient implements MqttClient {
        final AtomicBoolean           connected              = new AtomicBoolean(false);
        final AtomicInteger           connectCalls           = new AtomicInteger();
        final AtomicInteger           disconnectCalls        = new AtomicInteger();
        final AtomicReference<String> capturedUsername       = new AtomicReference<>();
        final AtomicReference<String> capturedPasswordString = new AtomicReference<>();
        final List<byte[]>            rawPasswordBuffers     = new CopyOnWriteArrayList<>();
        volatile Throwable            failConnectWith;
        volatile String               lastDisconnectReason;
        volatile Runnable             onConnectHook;

        @Override
        public CompletableFuture<Void> connect() {
            connectCalls.incrementAndGet();
            if (failConnectWith != null) {
                final CompletableFuture<Void> failed = new CompletableFuture<>();
                failed.completeExceptionally(failConnectWith);
                return failed;
            }
            connected.set(true);
            if (onConnectHook != null) {
                onConnectHook.run();
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> connect(final String username, final byte[] password) {
            connectCalls.incrementAndGet();
            capturedUsername.set(username);
            if (password != null) {
                capturedPasswordString.set(new String(password, UTF_8));
                rawPasswordBuffers.add(password);
            }
            if (failConnectWith != null) {
                final CompletableFuture<Void> failed = new CompletableFuture<>();
                failed.completeExceptionally(failConnectWith);
                return failed;
            }
            connected.set(true);
            if (onConnectHook != null) {
                onConnectHook.run();
            }
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Void> disconnect() {
            disconnectCalls.incrementAndGet();
            connected.set(false);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public boolean isConnected() {
            return connected.get();
        }

        @Override
        public long getConnectedTimestamp() {
            return connected.get() ? 1L : -1L;
        }

        @Override
        public String getLastDisconnectReason() {
            return lastDisconnectReason;
        }
    }
}
