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
package com.osgifx.console.ui.mcp;

import javax.inject.Inject;

import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.Log;

import com.osgifx.console.ui.mcp.dto.McpResourceFxDTO;

import javafx.fxml.FXML;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;

public final class ResourceDetailsFxController {

    @Log
    @Inject
    private FluentLogger logger;
    @FXML
    private TextField    uriLabel;
    @FXML
    private TextField    nameLabel;
    @FXML
    private TextField    kindLabel;
    @FXML
    private TextField    mimeTypeLabel;
    @FXML
    private TextArea     descriptionTextArea;

    @FXML
    public void initialize() {
        logger.atDebug().log("Resource details controller has been initialized");
    }

    public void initControls(final McpResourceFxDTO resource) {
        uriLabel.setText(resource.uriProperty().get());
        nameLabel.setText(resource.nameProperty().get());
        kindLabel.setText(resource.kindProperty().get());
        mimeTypeLabel.setText(resource.mimeTypeProperty().get());
        descriptionTextArea.setText(resource.descriptionProperty().get());
    }

}
