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
package com.osgifx.console.mcp;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Service interface to control the FX MCP Server.
 */
@ProviderType
public interface FxMcpServer {

    /**
     * Starts the MCP server.
     *
     * @throws Exception if the server fails to start
     */
    void start() throws Exception;

    /**
     * Stops the MCP server.
     *
     * @throws Exception if the server fails to stop
     */
    void stop() throws Exception;

    /**
     * Returns the HTTP port configured for the MCP server.
     *
     * @return the configured TCP port
     * @since 1.1
     */
    default int getPort() {
        return 8080;
    }

    /**
     * Configures or clears the optional Bearer token required in the HTTP
     * {@code Authorization} header. Passing {@code null} or a blank string
     * disables Bearer token authentication.
     *
     * @param authToken the Bearer token, or {@code null}/blank to disable authentication
     * @since 1.1
     */
    default void setAuthToken(final String authToken) {
        // default no-op
    }

    /**
     * Returns whether Bearer token authentication is currently enabled.
     *
     * @return {@code true} if requests must supply a valid Bearer token
     * @since 1.1
     */
    default boolean isAuthEnabled() {
        return false;
    }

}
