/*******************************************************************************
 * Copyright 2021-2026 Amit Kumar Mondal
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 ******************************************************************************/
package com.osgifx.console.agent.rpc.mqtt.api;

import java.nio.ByteBuffer;

/**
 * A data transfer format denoting an MQTT 5.0 message payload, topic
 * (referred to as {@code channel}), and request-response correlation metadata.
 */
public class Mqtt5Message {

    /** The binary message payload. */
    public ByteBuffer payload;

    /** The MQTT topic name on which the message is published or received. */
    public String     channel;

    /**
     * The MQTT 5.0 {@code Response Topic} packet property indicating where the
     * receiver should publish its reply, or {@code null} for responses and
     * one-way notifications.
     *
     * @since 1.1
     */
    public String     responseTopic;

    /**
     * The MQTT 5.0 {@code Correlation Data} packet property represented as a
     * UTF-8 string, used to correlate RPC responses with pending requests.
     *
     * @since 1.1
     */
    public String     correlationId;

    /**
     * Optional MQTT 5.0 {@code Message Expiry Interval} packet property in
     * seconds, or {@code null} when no expiry is configured.
     *
     * @since 1.1
     */
    public Long       expiryInterval;

}
