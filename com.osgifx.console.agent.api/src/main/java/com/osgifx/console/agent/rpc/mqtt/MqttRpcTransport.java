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

import java.io.Closeable;
import java.nio.ByteBuffer;

/**
 * Internal transport abstraction decoupling {@link MqttRPC} from optional OSGi
 * Messaging and ByteHue MQTT 5 packages so {@link MqttProvider#CUSTOM} runtimes
 * do not trigger eager classloading of uninstalled optional packages.
 */
interface MqttRpcTransport extends Closeable {

    interface IncomingMessageHandler {
        void handle(ByteBuffer payload, String replyTo, String correlationId);
    }

    void open();

    ByteBuffer sendRequest(String pubTopic,
                           String replyTopic,
                           byte[] payload,
                           long expirySeconds,
                           long timeoutMs) throws Exception;

    void sendResponse(String replyTopic, String correlationId, byte[] payload, long expirySeconds);

    @Override
    void close();
}
