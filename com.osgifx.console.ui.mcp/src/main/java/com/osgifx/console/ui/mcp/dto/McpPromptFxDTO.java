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
package com.osgifx.console.ui.mcp.dto;

import java.util.List;
import java.util.stream.Collectors;

import com.osgifx.console.mcp.dto.McpPromptArgumentDTO;
import com.osgifx.console.mcp.dto.McpPromptDTO;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

public final class McpPromptFxDTO {

    private final StringProperty name             = new SimpleStringProperty();
    private final StringProperty argumentsSummary = new SimpleStringProperty();
    private final StringProperty description      = new SimpleStringProperty();
    private final StringProperty argumentsJson    = new SimpleStringProperty();

    public McpPromptFxDTO(final McpPromptDTO dto, final String argumentsJsonText) {
        name.set(dto.name);
        argumentsSummary.set(summarizeArguments(dto.arguments));
        description.set(dto.description);
        argumentsJson.set(argumentsJsonText);
    }

    private static String summarizeArguments(final List<McpPromptArgumentDTO> arguments) {
        if (arguments == null || arguments.isEmpty()) {
            return "None";
        }
        return arguments.stream()
                .map(arg -> arg.name + (arg.required ? " (required)" : " (optional)"))
                .collect(Collectors.joining(", "));
    }

    public StringProperty nameProperty() {
        return name;
    }

    public StringProperty argumentsSummaryProperty() {
        return argumentsSummary;
    }

    public StringProperty descriptionProperty() {
        return description;
    }

    public StringProperty argumentsJsonProperty() {
        return argumentsJson;
    }

}
