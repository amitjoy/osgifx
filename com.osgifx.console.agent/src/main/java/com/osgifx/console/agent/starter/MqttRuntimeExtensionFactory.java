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

import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

import in.bytehue.messaging.mqtt5.api.MqttCommandExtension;

/**
 * Isolated factory for registering an {@link MqttCommandExtension} service when
 * {@code in.bytehue.messaging.mqtt5.api} is wired into the target runtime.
 */
final class MqttRuntimeExtensionFactory {

    private MqttRuntimeExtensionFactory() {
        throw new IllegalAccessError("Cannot be instantiated");
    }

    static ServiceRegistration<?> register(final BundleContext bundleContext,
                                           final String provider,
                                           final String pubTopic,
                                           final String subTopic) {
        final MqttCommandExtension extension = new MqttCommandExtension() {
            @Override
            public String rowName() {
                return "OSGi.fx Agent";
            }

            @Override
            public String rowValue() {
                return "RUNNING [provider=" + provider + ", pub=" + pubTopic + ", sub=" + subTopic + "]";
            }
        };
        return bundleContext.registerService(MqttCommandExtension.class, extension, null);
    }
}
