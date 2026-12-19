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

/**
 * Selects the underlying MQTT 5 messaging transport used by {@link MqttRPC}.
 */
public enum MqttProvider {

    /**
     * Uses OSGi Messaging ({@code org.osgi.service.messaging}) and ByteHue's
     * {@code MqttRequestMultiplexer}.
     */
    OSGI_MESSAGING,

    /**
     * Uses custom {@code Mqtt5Publisher} and {@code Mqtt5Subscriber} OSGi services
     * without requiring {@code org.osgi.service.messaging} on the runtime.
     */
    CUSTOM
}
