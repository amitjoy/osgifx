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

import com.osgifx.console.mcp.dto.McpResourceDTO;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;

public final class McpResourceFxDTO {

    private final StringProperty uri         = new SimpleStringProperty();
    private final StringProperty name        = new SimpleStringProperty();
    private final StringProperty kind        = new SimpleStringProperty();
    private final StringProperty mimeType    = new SimpleStringProperty();
    private final StringProperty description = new SimpleStringProperty();

    public McpResourceFxDTO(final McpResourceDTO dto) {
        uri.set(dto.uri);
        name.set(dto.name);
        kind.set(dto.isTemplate ? "URI Template" : "Snapshot");
        mimeType.set(dto.mimeType);
        description.set(dto.description);
    }

    public StringProperty uriProperty() {
        return uri;
    }

    public StringProperty nameProperty() {
        return name;
    }

    public StringProperty kindProperty() {
        return kind;
    }

    public StringProperty mimeTypeProperty() {
        return mimeType;
    }

    public StringProperty descriptionProperty() {
        return description;
    }

}
