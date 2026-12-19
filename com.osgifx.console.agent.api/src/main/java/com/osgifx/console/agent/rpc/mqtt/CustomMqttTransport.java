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

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import org.osgi.util.promise.Promise;
import org.osgi.util.pushstream.PushStream;
import org.osgi.util.tracker.ServiceTracker;
import org.osgi.util.tracker.ServiceTrackerCustomizer;

import com.j256.simplelogging.FluentLogger;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Message;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Publisher;
import com.osgifx.console.agent.rpc.mqtt.api.Mqtt5Subscriber;

final class CustomMqttTransport implements MqttRpcTransport {

    private final BundleContext                                    bundleContext;
    private final String                                           subTopic;
    private final AtomicBoolean                                    stopped;
    private final FluentLogger                                     logger;
    private final IncomingMessageHandler                           incomingHandler;
    private final ServiceTracker<Mqtt5Publisher, Mqtt5Publisher>   publisherTracker;
    private final ServiceTracker<Mqtt5Subscriber, Mqtt5Subscriber> subscriberTracker;
    private final Map<String, CompletableFuture<ByteBuffer>>       pendingRequests = new ConcurrentHashMap<>();

    // Subscription lifecycle state (guarded by subscriptionLock)
    private final ReentrantLock      subscriptionLock = new ReentrantLock();
    private Mqtt5Subscriber          activeSubscriber;
    private PushStream<Mqtt5Message> activeRequestSubscription;
    private PushStream<Mqtt5Message> activeReplySubscription;
    private String                   replySubscribedTopic;
    private long                     subscriberGeneration;
    private boolean                  subscribingRequest;

    static MqttRpcTransport create(final BundleContext bundleContext,
                                   final String subTopic,
                                   final AtomicBoolean stopped,
                                   final FluentLogger logger,
                                   final IncomingMessageHandler incomingHandler) {
        return new CustomMqttTransport(bundleContext, subTopic, stopped, logger, incomingHandler);
    }

    private CustomMqttTransport(final BundleContext bundleContext,
                                final String subTopic,
                                final AtomicBoolean stopped,
                                final FluentLogger logger,
                                final IncomingMessageHandler incomingHandler) {
        this.bundleContext     = bundleContext;
        this.subTopic          = subTopic;
        this.stopped           = stopped;
        this.logger            = logger;
        this.incomingHandler   = incomingHandler;
        this.publisherTracker  = new ServiceTracker<>(bundleContext, Mqtt5Publisher.class, null);
        this.subscriberTracker = new ServiceTracker<>(bundleContext, Mqtt5Subscriber.class,
                                                      createSubscriberCustomizer());
    }

    @Override
    public void open() {
        publisherTracker.open();
        subscriberTracker.open();
    }

    @Override
    public void close() {
        PushStream<Mqtt5Message> reqStreamToClose   = null;
        PushStream<Mqtt5Message> replyStreamToClose = null;
        subscriptionLock.lock();
        try {
            reqStreamToClose          = activeRequestSubscription;
            replyStreamToClose        = activeReplySubscription;
            activeRequestSubscription = null;
            activeReplySubscription   = null;
            replySubscribedTopic      = null;
            activeSubscriber          = null;
        } finally {
            subscriptionLock.unlock();
        }
        closeStreamQuietly(reqStreamToClose);
        closeStreamQuietly(replyStreamToClose);
        failPendingRequests(new IOException("MQTT RPC channel closed"));
        subscriberTracker.close();
        publisherTracker.close();
    }

    @Override
    public ByteBuffer sendRequest(final String pubTopic,
                                  final String replyTopic,
                                  final byte[] payload,
                                  final long expirySeconds,
                                  final long timeoutMs) throws Exception {
        final Mqtt5Publisher publisher = publisherTracker.getService();
        if (publisher == null) {
            throw new IOException("Mqtt5Publisher is unavailable");
        }

        ensureReplySubscription(replyTopic);

        final String                        correlationId = UUID.randomUUID().toString();
        final CompletableFuture<ByteBuffer> future        = new CompletableFuture<>();
        if (pendingRequests.putIfAbsent(correlationId, future) != null) {
            throw new IllegalStateException("Duplicate correlation ID in flight: " + correlationId);
        }

        try {
            final Mqtt5Message requestMsg = new Mqtt5Message();
            requestMsg.channel        = pubTopic;
            requestMsg.responseTopic  = replyTopic;
            requestMsg.correlationId  = correlationId;
            requestMsg.expiryInterval = expirySeconds;
            requestMsg.payload        = ByteBuffer.wrap(payload);

            publisher.publish(requestMsg);
            return future.get(timeoutMs, MILLISECONDS);
        } catch (final ExecutionException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        } finally {
            pendingRequests.remove(correlationId);
        }
    }

    @Override
    public void sendResponse(final String replyTopic,
                             final String correlationId,
                             final byte[] payload,
                             final long expirySeconds) {
        final Mqtt5Publisher publisher = publisherTracker.getService();
        if (publisher != null) {
            try {
                final Mqtt5Message responseMsg = new Mqtt5Message();
                responseMsg.channel        = replyTopic;
                responseMsg.correlationId  = correlationId;
                responseMsg.expiryInterval = expirySeconds;
                responseMsg.payload        = ByteBuffer.wrap(payload);
                publisher.publish(responseMsg);
            } catch (final Exception e) {
                logger.atError().msg("Failed to send custom MQTT RPC response").throwable(e).log();
            }
        }
    }

    private ServiceTrackerCustomizer<Mqtt5Subscriber, Mqtt5Subscriber> createSubscriberCustomizer() {
        return new ServiceTrackerCustomizer<Mqtt5Subscriber, Mqtt5Subscriber>() {
            @Override
            public Mqtt5Subscriber addingService(final ServiceReference<Mqtt5Subscriber> reference) {
                final Mqtt5Subscriber service = bundleContext.getService(reference);
                if (service == null) {
                    return null;
                }
                subscriptionLock.lock();
                try {
                    if (activeSubscriber == null) {
                        activeSubscriber = service;
                        subscriberGeneration++;
                    }
                } finally {
                    subscriptionLock.unlock();
                }
                syncRequestSubscription();
                return service;
            }

            @Override
            public void modifiedService(final ServiceReference<Mqtt5Subscriber> reference,
                                        final Mqtt5Subscriber service) {
                // No-op
            }

            @Override
            public void removedService(final ServiceReference<Mqtt5Subscriber> reference,
                                       final Mqtt5Subscriber service) {
                PushStream<Mqtt5Message> reqStreamToClose   = null;
                PushStream<Mqtt5Message> replyStreamToClose = null;
                subscriptionLock.lock();
                try {
                    if (activeSubscriber == service) {
                        reqStreamToClose          = activeRequestSubscription;
                        replyStreamToClose        = activeReplySubscription;
                        activeRequestSubscription = null;
                        activeReplySubscription   = null;
                        replySubscribedTopic      = null;
                        activeSubscriber          = subscriberTracker.getService();
                        subscriberGeneration++;
                    }
                } finally {
                    subscriptionLock.unlock();
                }
                closeStreamQuietly(reqStreamToClose);
                closeStreamQuietly(replyStreamToClose);
                bundleContext.ungetService(reference);
                syncRequestSubscription();
            }
        };
    }

    private void syncRequestSubscription() {
        PushStream<Mqtt5Message> streamToClose    = null;
        Mqtt5Subscriber          subscriberToUse  = null;
        long                     targetGeneration = 0L;

        subscriptionLock.lock();
        try {
            if (stopped.get() || activeSubscriber == null) {
                streamToClose             = activeRequestSubscription;
                activeRequestSubscription = null;
            } else if (activeRequestSubscription == null && !subscribingRequest && subTopic != null
                    && !subTopic.trim().isEmpty()) {
                subscribingRequest = true;
                subscriberToUse    = activeSubscriber;
                targetGeneration   = subscriberGeneration;
            }
        } finally {
            subscriptionLock.unlock();
        }

        closeStreamQuietly(streamToClose);

        if (subscriberToUse == null) {
            return;
        }

        PushStream<Mqtt5Message> newStream = null;
        try {
            newStream = subscriberToUse.subscribe(subTopic);
            if (newStream != null) {
                final PushStream<Mqtt5Message> registeredStream = newStream;
                final Promise<Void>            closedPromise    = registeredStream.forEach(msg -> {
                    if (!stopped.get() && msg != null && msg.payload != null) {
                        incomingHandler.handle(msg.payload, msg.responseTopic, msg.correlationId);
                    }
                });
                if (closedPromise != null) {
                    closedPromise.onResolve(() -> {
                        subscriptionLock.lock();
                        try {
                            if (activeRequestSubscription == registeredStream) {
                                activeRequestSubscription = null;
                            }
                        } finally {
                            subscriptionLock.unlock();
                        }
                    });
                }
            }
        } catch (final Exception e) {
            logger.atWarn().msg("Failed to subscribe to custom MQTT RPC topic '{}'").arg(subTopic).throwable(e).log();
            closeStreamQuietly(newStream);
            newStream = null;
        }

        PushStream<Mqtt5Message> staleStream = null;
        boolean                  retryNeeded = false;

        subscriptionLock.lock();
        try {
            subscribingRequest = false;
            final boolean epochChanged = subscriberGeneration != targetGeneration
                    || activeSubscriber != subscriberToUse;
            if (newStream != null) {
                if (stopped.get() || activeSubscriber == null || epochChanged) {
                    staleStream = newStream;
                } else {
                    activeRequestSubscription = newStream;
                }
            }
            if (!stopped.get() && activeSubscriber != null && activeRequestSubscription == null && epochChanged) {
                retryNeeded = true;
            }
        } finally {
            subscriptionLock.unlock();
        }

        closeStreamQuietly(staleStream);
        if (retryNeeded) {
            syncRequestSubscription();
        }
    }

    private void ensureReplySubscription(final String replyTopic) throws IOException {
        subscriptionLock.lock();
        try {
            if (stopped.get()) {
                throw new IOException("MQTT RPC channel closed");
            }
            if (activeReplySubscription != null && replyTopic.equals(replySubscribedTopic)) {
                return;
            }
            final Mqtt5Subscriber subscriber = activeSubscriber != null ? activeSubscriber
                    : subscriberTracker.getService();
            if (subscriber == null) {
                throw new IOException("Mqtt5Subscriber is unavailable");
            }
            if (activeSubscriber == null) {
                activeSubscriber = subscriber;
            }

            closeStreamQuietly(activeReplySubscription);
            activeReplySubscription = null;
            replySubscribedTopic    = null;

            final PushStream<Mqtt5Message> stream = subscriber.subscribe(replyTopic);
            if (stream == null) {
                throw new IOException("Mqtt5Subscriber returned null PushStream for " + replyTopic);
            }
            final Promise<Void> closedPromise = stream.forEach(msg -> {
                if (msg != null && msg.correlationId != null) {
                    final CompletableFuture<ByteBuffer> waiter = pendingRequests.remove(msg.correlationId);
                    if (waiter != null) {
                        waiter.complete(msg.payload != null ? msg.payload : ByteBuffer.allocate(0));
                    }
                }
            });
            activeReplySubscription = stream;
            replySubscribedTopic    = replyTopic;
            if (closedPromise != null) {
                closedPromise.onResolve(() -> {
                    subscriptionLock.lock();
                    try {
                        if (activeReplySubscription == stream) {
                            activeReplySubscription = null;
                            replySubscribedTopic    = null;
                        }
                    } finally {
                        subscriptionLock.unlock();
                    }
                });
            }
        } finally {
            subscriptionLock.unlock();
        }
    }

    private void failPendingRequests(final Throwable cause) {
        final List<String> keys = new ArrayList<>(pendingRequests.keySet());
        for (final String key : keys) {
            final CompletableFuture<ByteBuffer> waiter = pendingRequests.remove(key);
            if (waiter != null) {
                waiter.completeExceptionally(cause);
            }
        }
    }

    private void closeStreamQuietly(final PushStream<Mqtt5Message> stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (final Exception e) {
                logger.atDebug().msg("Error closing custom MQTT RPC subscription stream").throwable(e).log();
            }
        }
    }
}
