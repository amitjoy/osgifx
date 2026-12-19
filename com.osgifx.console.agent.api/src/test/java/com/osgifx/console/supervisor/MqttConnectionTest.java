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
package com.osgifx.console.supervisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class MqttConnectionTest {

    @Test
    public void builderPopulatesAllConfiguredFields() {
        final MqttConnection connection = MqttConnection.builder()
                .clientId("osgifx-gateway-01")
                .server("broker.example.org")
                .port(8883)
                .timeout(15_000)
                .username("device-user")
                .password("s3cr3t")
                .tokenConfig("{\"authServerURL\":\"https://auth.example.org/token\"}")
                .pubTopic("osgifx/agent/in")
                .subTopic("osgifx/agent/out")
                .lwtTopic("osgifx/agent/lwt")
                .build();

        assertEquals("osgifx-gateway-01", connection.clientId());
        assertEquals("broker.example.org", connection.server());
        assertEquals(8883, connection.port());
        assertEquals(15_000, connection.timeout());
        assertEquals("device-user", connection.username());
        assertEquals("s3cr3t", connection.password());
        assertEquals("{\"authServerURL\":\"https://auth.example.org/token\"}", connection.tokenConfig());
        assertEquals("osgifx/agent/in", connection.pubTopic());
        assertEquals("osgifx/agent/out", connection.subTopic());
        assertEquals("osgifx/agent/lwt", connection.lwtTopic());
    }

    @Test
    public void builderAllowsNullOptionalAuthenticationAndLwtFields() {
        final MqttConnection connection = MqttConnection.builder()
                .clientId("osgifx-anon-client")
                .server("localhost")
                .port(1883)
                .timeout(0)
                .username(null)
                .password(null)
                .tokenConfig(null)
                .pubTopic("agent/in")
                .subTopic("agent/out")
                .lwtTopic(null)
                .build();

        assertNull(connection.username());
        assertNull(connection.password());
        assertNull(connection.tokenConfig());
        assertNull(connection.lwtTopic());
        assertEquals(0, connection.timeout());
    }

    @ParameterizedTest
    @ValueSource(strings = { "+", "#", "gateway/+/01", "gateway/#", "client+id", "client#id" })
    public void builderRejectsClientIdsContainingMqttWildcards(final String invalidClientId) {
        assertThrows(IllegalArgumentException.class,
                () -> MqttConnection.builder().clientId(invalidClientId));
    }

    @Test
    public void builderRejectsNullRequiredFields() {
        assertThrows(NullPointerException.class, () -> MqttConnection.builder().clientId(null));
        assertThrows(NullPointerException.class, () -> MqttConnection.builder().server(null));
        assertThrows(NullPointerException.class, () -> MqttConnection.builder().pubTopic(null));
        assertThrows(NullPointerException.class, () -> MqttConnection.builder().subTopic(null));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 1883, 8883, 18884, 65_535 })
    public void builderAcceptsValidTcpPorts(final int validPort) {
        final MqttConnection connection = MqttConnection.builder()
                .clientId("client-1")
                .server("localhost")
                .port(validPort)
                .pubTopic("in")
                .subTopic("out")
                .build();
        assertEquals(validPort, connection.port());
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 0, 65_536, 70_000 })
    public void builderRejectsOutOfRangePorts(final int invalidPort) {
        assertThrows(IllegalArgumentException.class,
                () -> MqttConnection.builder().port(invalidPort));
    }

    @Test
    public void builderValidatesTimeoutBounds() {
        assertEquals(-1, MqttConnection.builder()
                .clientId("client-1")
                .server("localhost")
                .port(1883)
                .timeout(-1)
                .pubTopic("in")
                .subTopic("out")
                .build()
                .timeout());

        assertThrows(IllegalArgumentException.class,
                () -> MqttConnection.builder().timeout(-2));
    }
}
