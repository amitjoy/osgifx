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
package com.osgifx.console.agent.rpc.mqtt;

import static in.bytehue.messaging.mqtt5.api.MqttMessageConstants.MQTT_CONNECTION_READY_CONDITION;
import static in.bytehue.messaging.mqtt5.api.MqttMessageConstants.Extension.MESSAGE_EXPIRY_INTERVAL;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import org.osgi.framework.BundleContext;
import org.osgi.framework.Filter;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceObjects;
import org.osgi.framework.ServiceReference;
import org.osgi.service.messaging.Message;
import org.osgi.service.messaging.MessageContext;
import org.osgi.service.messaging.MessageContextBuilder;
import org.osgi.service.messaging.MessagePublisher;
import org.osgi.service.messaging.MessageSubscription;
import org.osgi.util.promise.Promise;
import org.osgi.util.promise.TimeoutException;
import org.osgi.util.pushstream.PushStream;
import org.osgi.util.tracker.ServiceTracker;
import org.osgi.util.tracker.ServiceTrackerCustomizer;

import com.j256.simplelogging.FluentLogger;

import in.bytehue.messaging.mqtt5.api.CancellablePromise;
import in.bytehue.messaging.mqtt5.api.MqttRequestMultiplexer;

final class OsgiMessagingMqttTransport implements MqttRpcTransport {

    private final BundleContext                                                  bundleContext;
    private final String                                                         subTopic;
    private final AtomicBoolean                                                  stopped;
    private final FluentLogger                                                   logger;
    private final IncomingMessageHandler                                         incomingHandler;
    private final ServiceTracker<MqttRequestMultiplexer, MqttRequestMultiplexer> multiplexerTracker;
    private final ServiceTracker<MessageContextBuilder, MessageContextBuilder>   contextBuilderTracker;
    private final ServiceTracker<MessagePublisher, MessagePublisher>             publisherTracker;
    private final ServiceTracker<MessageSubscription, MessageSubscription>       subscriptionTracker;
    private final ServiceTracker<Object, Object>                                 connectionReadyTracker;

    // Subscription lifecycle state (guarded by subscriptionLock)
    private final ReentrantLock subscriptionLock = new ReentrantLock();
    private MessageSubscription activeSubscriber;
    private PushStream<Message> activeSubscription;
    private int                 readyConditionCount;
    private long                connectionGeneration;
    private boolean             subscribing;

    static MqttRpcTransport create(final BundleContext bundleContext,
                                   final String subTopic,
                                   final AtomicBoolean stopped,
                                   final FluentLogger logger,
                                   final IncomingMessageHandler incomingHandler) {
        return new OsgiMessagingMqttTransport(bundleContext, subTopic, stopped, logger, incomingHandler);
    }

    private OsgiMessagingMqttTransport(final BundleContext bundleContext,
                                       final String subTopic,
                                       final AtomicBoolean stopped,
                                       final FluentLogger logger,
                                       final IncomingMessageHandler incomingHandler) {
        this.bundleContext          = bundleContext;
        this.subTopic               = subTopic;
        this.stopped                = stopped;
        this.logger                 = logger;
        this.incomingHandler        = incomingHandler;
        this.multiplexerTracker     = new ServiceTracker<>(bundleContext, MqttRequestMultiplexer.class, null);
        this.contextBuilderTracker  = new ServiceTracker<>(bundleContext, MessageContextBuilder.class, null);
        this.publisherTracker       = new ServiceTracker<>(bundleContext, MessagePublisher.class, null);
        this.subscriptionTracker    = new ServiceTracker<>(bundleContext, MessageSubscription.class,
                                                           createSubscriptionCustomizer());
        this.connectionReadyTracker = new ServiceTracker<>(bundleContext, createConnectionReadyFilter(),
                                                           createConnectionReadyCustomizer());
    }

    @Override
    public void open() {
        multiplexerTracker.open();
        contextBuilderTracker.open();
        publisherTracker.open();
        subscriptionTracker.open();
        connectionReadyTracker.open();
    }

    @Override
    public void close() {
        closeActiveSubscription();
        connectionReadyTracker.close();
        subscriptionTracker.close();
        multiplexerTracker.close();
        contextBuilderTracker.close();
        publisherTracker.close();
    }

    @Override
    public ByteBuffer sendRequest(final String pubTopic,
                                  final String replyTopic,
                                  final byte[] payload,
                                  final long expirySeconds,
                                  final long timeoutMs) throws Exception {
        final MqttRequestMultiplexer multiplexer = multiplexerTracker.getService();
        if (multiplexer == null) {
            throw new IOException("MqttRequestMultiplexer is unavailable");
        }

        final Message request = withMessageContextBuilder(
                mcb -> mcb.channel(pubTopic).replyTo(replyTopic)
                        .correlationId(UUID.randomUUID().toString())
                        .extensionEntry(MESSAGE_EXPIRY_INTERVAL, expirySeconds)
                        .content(ByteBuffer.wrap(payload)).buildMessage());

        // Acquire a separate prototype builder so responseCtx does not mutate request's channel
        final MessageContext responseCtx = withMessageContextBuilder(
                mcb -> mcb.channel(replyTopic).buildContext());

        final CancellablePromise<Message> promise  = multiplexer.request(request, responseCtx);
        final Message                     response = promise.timeout(timeoutMs).onFailure(failure -> {
            if (failure instanceof TimeoutException) {
                promise.cancel();
            }
        }).getValue();
        final ByteBuffer responsePayload = response.payload();
        return responsePayload != null ? responsePayload : ByteBuffer.allocate(0);
    }

    @Override
    public void sendResponse(final String replyTopic,
                             final String correlationId,
                             final byte[] payload,
                             final long expirySeconds) {
        final Optional<MessagePublisher> publisherOpt = Optional.ofNullable(publisherTracker.getService());
        if (publisherOpt.isPresent()) {
            try {
                withMessageContextBuilder(mcb -> {
                    final Message responseMsg = mcb.channel(replyTopic).correlationId(correlationId)
                            .extensionEntry(MESSAGE_EXPIRY_INTERVAL, expirySeconds)
                            .content(ByteBuffer.wrap(payload)).buildMessage();
                    publisherOpt.get().publish(responseMsg);
                    return null;
                });
            } catch (final Exception e) {
                logger.atError().msg("Failed to send RPC response").throwable(e).log();
            }
        }
    }

    private <T> T withMessageContextBuilder(final Function<MessageContextBuilder, T> action) throws IOException {
        final ServiceReference<MessageContextBuilder> ref = contextBuilderTracker.getServiceReference();
        if (ref == null) {
            throw new IOException("MessageContextBuilder service unavailable");
        }

        final ServiceObjects<MessageContextBuilder> serviceObjects = bundleContext.getServiceObjects(ref);
        if (serviceObjects == null) {
            throw new IOException("ServiceObjects for MessageContextBuilder unavailable");
        }

        final MessageContextBuilder builder = serviceObjects.getService();
        if (builder == null) {
            throw new IOException("MessageContextBuilder instance is null");
        }

        try {
            return action.apply(builder);
        } finally {
            serviceObjects.ungetService(builder);
        }
    }

    private static Filter createConnectionReadyFilter() {
        try {
            return FrameworkUtil.createFilter(MQTT_CONNECTION_READY_CONDITION);
        } catch (final InvalidSyntaxException e) {
            throw new IllegalStateException("Invalid MQTT connection ready filter", e);
        }
    }

    private ServiceTrackerCustomizer<MessageSubscription, MessageSubscription> createSubscriptionCustomizer() {
        return new ServiceTrackerCustomizer<MessageSubscription, MessageSubscription>() {
            @Override
            public MessageSubscription addingService(final ServiceReference<MessageSubscription> reference) {
                final MessageSubscription service = bundleContext.getService(reference);
                if (service == null) {
                    return null;
                }
                subscriptionLock.lock();
                try {
                    if (activeSubscriber == null) {
                        activeSubscriber = service;
                    }
                } finally {
                    subscriptionLock.unlock();
                }
                syncSubscription();
                return service;
            }

            @Override
            public void modifiedService(final ServiceReference<MessageSubscription> reference,
                                        final MessageSubscription service) {
                // No-op
            }

            @Override
            public void removedService(final ServiceReference<MessageSubscription> reference,
                                       final MessageSubscription service) {
                PushStream<Message> streamToClose = null;
                subscriptionLock.lock();
                try {
                    if (activeSubscriber == service) {
                        streamToClose      = activeSubscription;
                        activeSubscription = null;
                        activeSubscriber   = subscriptionTracker.getService();
                    }
                } finally {
                    subscriptionLock.unlock();
                }
                closeStreamQuietly(streamToClose);
                bundleContext.ungetService(reference);
                syncSubscription();
            }
        };
    }

    private ServiceTrackerCustomizer<Object, Object> createConnectionReadyCustomizer() {
        return new ServiceTrackerCustomizer<Object, Object>() {
            @Override
            public Object addingService(final ServiceReference<Object> reference) {
                final Object service = bundleContext.getService(reference);
                if (service == null) {
                    return null;
                }
                subscriptionLock.lock();
                try {
                    readyConditionCount++;
                    connectionGeneration++;
                } finally {
                    subscriptionLock.unlock();
                }
                syncSubscription();
                return service;
            }

            @Override
            public void modifiedService(final ServiceReference<Object> reference, final Object service) {
                // No-op
            }

            @Override
            public void removedService(final ServiceReference<Object> reference, final Object service) {
                PushStream<Message> streamToClose = null;
                subscriptionLock.lock();
                try {
                    readyConditionCount = Math.max(0, readyConditionCount - 1);
                    if (readyConditionCount == 0) {
                        streamToClose      = activeSubscription;
                        activeSubscription = null;
                    }
                } finally {
                    subscriptionLock.unlock();
                }
                closeStreamQuietly(streamToClose);
                bundleContext.ungetService(reference);
            }
        };
    }

    private void syncSubscription() {
        PushStream<Message> streamToClose    = null;
        MessageSubscription subscriberToUse  = null;
        long                targetGeneration = 0L;

        subscriptionLock.lock();
        try {
            if (stopped.get() || readyConditionCount <= 0 || activeSubscriber == null) {
                streamToClose      = activeSubscription;
                activeSubscription = null;
            } else if (activeSubscription == null && !subscribing && subTopic != null && !subTopic.trim().isEmpty()) {
                subscribing      = true;
                subscriberToUse  = activeSubscriber;
                targetGeneration = connectionGeneration;
            }
        } finally {
            subscriptionLock.unlock();
        }

        closeStreamQuietly(streamToClose);

        if (subscriberToUse == null) {
            return;
        }

        PushStream<Message> newStream = null;
        try {
            newStream = subscriberToUse.subscribe(subTopic);
            if (newStream != null) {
                final PushStream<Message> registeredStream = newStream;
                final Promise<Void>       closedPromise    = registeredStream.forEach(msg -> {
                    if (!stopped.get() && msg != null) {
                        final MessageContext ctx = msg.getContext();
                        incomingHandler.handle(msg.payload(),
                                ctx != null ? ctx.getReplyToChannel() : null,
                                ctx != null ? ctx.getCorrelationId() : null);
                    }
                });
                if (closedPromise != null) {
                    closedPromise.onResolve(() -> {
                        subscriptionLock.lock();
                        try {
                            if (activeSubscription == registeredStream) {
                                activeSubscription = null;
                            }
                        } finally {
                            subscriptionLock.unlock();
                        }
                    });
                }
            }
        } catch (final Exception e) {
            logger.atWarn().msg("Failed to subscribe to MQTT RPC topic '{}'").arg(subTopic).throwable(e).log();
            closeStreamQuietly(newStream);
            newStream = null;
        }

        PushStream<Message> staleStream = null;
        boolean             retryNeeded = false;

        subscriptionLock.lock();
        try {
            subscribing = false;
            final boolean epochChanged = connectionGeneration != targetGeneration
                    || activeSubscriber != subscriberToUse;
            if (newStream != null) {
                if (stopped.get() || readyConditionCount <= 0 || epochChanged) {
                    staleStream = newStream;
                } else {
                    activeSubscription = newStream;
                }
            }
            if (!stopped.get() && readyConditionCount > 0 && activeSubscriber != null && activeSubscription == null
                    && epochChanged) {
                retryNeeded = true;
            }
        } finally {
            subscriptionLock.unlock();
        }

        closeStreamQuietly(staleStream);
        if (retryNeeded) {
            syncSubscription();
        }
    }

    private void closeActiveSubscription() {
        PushStream<Message> streamToClose = null;
        subscriptionLock.lock();
        try {
            streamToClose      = activeSubscription;
            activeSubscription = null;
        } finally {
            subscriptionLock.unlock();
        }
        closeStreamQuietly(streamToClose);
    }

    private void closeStreamQuietly(final PushStream<Message> stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (final Exception e) {
                logger.atDebug().msg("Error closing MQTT RPC subscription stream").throwable(e).log();
            }
        }
    }
}
