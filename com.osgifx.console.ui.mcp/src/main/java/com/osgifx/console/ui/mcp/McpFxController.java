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

import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

import javax.inject.Inject;
import javax.inject.Named;

import org.controlsfx.control.table.TableFilter;
import org.controlsfx.control.table.TableRowExpanderColumn;
import org.controlsfx.control.table.TableRowExpanderColumn.TableRowDataFeatures;
import org.eclipse.e4.core.contexts.ContextInjectionFactory;
import org.eclipse.e4.core.contexts.IEclipseContext;
import org.eclipse.e4.core.di.annotations.Optional;
import org.eclipse.e4.core.di.extensions.OSGiBundle;
import org.eclipse.fx.core.ThreadSynchronize;
import org.eclipse.fx.core.di.LocalInstance;
import org.eclipse.fx.core.log.FluentLogger;
import org.eclipse.fx.core.log.Log;
import org.osgi.framework.BundleContext;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.osgifx.console.executor.Executor;
import com.osgifx.console.mcp.FxMcpServer;
import com.osgifx.console.mcp.data.McpDataProvider;
import com.osgifx.console.ui.mcp.dialog.McpConfigDialog;
import com.osgifx.console.ui.mcp.dto.McpLogDTO;
import com.osgifx.console.ui.mcp.dto.McpPromptFxDTO;
import com.osgifx.console.ui.mcp.dto.McpResourceFxDTO;
import com.osgifx.console.ui.mcp.dto.McpToolDTO;
import com.osgifx.console.util.fx.Fx;
import com.osgifx.console.util.fx.PeekablePasswordField;

import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.fxml.FXMLLoader;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;

public final class McpFxController {

    @Log
    @Inject
    private FluentLogger                    logger;
    @Inject
    @LocalInstance
    private FXMLLoader                      loader;
    @FXML
    private BorderPane                      root;
    @FXML
    private Button                          actionButton;
    @FXML
    private PeekablePasswordField           authTokenField;
    @FXML
    private Button                          generateTokenButton;
    @FXML
    private Button                          refreshLogsButton;
    @FXML
    private Button                          clearLogsButton;
    @FXML
    private Button                          configInfoButton;
    @FXML
    private Label                           statusLabel;
    @FXML
    private TableView<McpToolDTO>               toolsTable;
    @FXML
    private TableColumn<McpToolDTO, String>     nameColumn;
    @FXML
    private TableColumn<McpToolDTO, String>     descriptionColumn;
    @FXML
    private TableView<McpResourceFxDTO>         resourcesTable;
    @FXML
    private TableColumn<McpResourceFxDTO, String> resourceUriColumn;
    @FXML
    private TableColumn<McpResourceFxDTO, String> resourceKindColumn;
    @FXML
    private TableColumn<McpResourceFxDTO, String> resourceMimeTypeColumn;
    @FXML
    private TableColumn<McpResourceFxDTO, String> resourceDescriptionColumn;
    @FXML
    private TableView<McpPromptFxDTO>           promptsTable;
    @FXML
    private TableColumn<McpPromptFxDTO, String> promptNameColumn;
    @FXML
    private TableColumn<McpPromptFxDTO, String> promptArgumentsColumn;
    @FXML
    private TableColumn<McpPromptFxDTO, String> promptDescriptionColumn;
    @FXML
    private TableView<McpLogDTO>                logsTable;
    @FXML
    private TableColumn<McpLogDTO, String>      timestampColumn;
    @FXML
    private TableColumn<McpLogDTO, String>      typeColumn;

    @Inject
    @Optional
    private McpDataProvider   mcpDataProvider;
    @Inject
    @OSGiBundle
    private BundleContext     bundleContext;
    @Inject
    private IEclipseContext   eclipseContext;
    @Inject
    private ThreadSynchronize threadSync;
    @Inject
    @Named("is_connected")
    private boolean           isConnected;
    @Inject
    private Executor          executor;
    @Inject
    @Optional
    private FxMcpServer       fxMcpServer;

    private final ObservableList<McpToolDTO>       tools        = FXCollections.observableArrayList();
    private final ObservableList<McpResourceFxDTO> resources    = FXCollections.observableArrayList();
    private final ObservableList<McpPromptFxDTO>   prompts      = FXCollections.observableArrayList();
    private final ObservableList<McpLogDTO>        logs         = FXCollections.observableArrayList();
    private final Gson                             gson         = new GsonBuilder().setPrettyPrinting()
            .disableHtmlEscaping().create();
    private static final SecureRandom              TOKEN_RANDOM = new SecureRandom();
    private TableRowDataFeatures<McpToolDTO>       previouslyExpandedTool;
    private TableRowDataFeatures<McpResourceFxDTO> previouslyExpandedResource;
    private TableRowDataFeatures<McpPromptFxDTO>   previouslyExpandedPrompt;
    private TableRowDataFeatures<McpLogDTO>        previouslyExpandedLog;
    private boolean                                isInitialized;

    @FXML
    public void initialize() {
        initButtonIcons();
        if (!isConnected) {
            Fx.addTablePlaceholderWhenDisconnected(toolsTable);
            Fx.addTablePlaceholderWhenDisconnected(resourcesTable);
            Fx.addTablePlaceholderWhenDisconnected(promptsTable);
            Fx.addTablePlaceholderWhenDisconnected(logsTable);
            actionButton.setDisable(true);
            authTokenField.setDisable(true);
            generateTokenButton.setDisable(true);
            refreshLogsButton.setDisable(true);
            clearLogsButton.setDisable(true);
            statusLabel.setDisable(true);
            return;
        }
        try {
            if (!isInitialized) {
                if (mcpDataProvider == null) {
                    actionButton.setDisable(true);
                    authTokenField.setDisable(true);
                    generateTokenButton.setDisable(true);
                    refreshLogsButton.setDisable(true);
                    clearLogsButton.setDisable(true);
                    statusLabel.setText("Status: UNAVAILABLE");
                    Fx.showErrorNotification("Model Context Protocol", "MCP data provider service is unavailable");
                    return;
                }
                if (fxMcpServer == null) {
                    actionButton.setDisable(true);
                    authTokenField.setDisable(true);
                    generateTokenButton.setDisable(true);
                    refreshLogsButton.setDisable(true);
                    clearLogsButton.setDisable(true);
                    statusLabel.setText("Status: UNAVAILABLE");
                    Fx.showErrorNotification("Model Context Protocol", "MCP server is unavailable");
                    return;
                }
                initToolsTable();
                initResourcesTable();
                initPromptsTable();
                initLogsTable();
                Fx.disableSelectionModel(toolsTable, resourcesTable, promptsTable, logsTable);
                isInitialized = true;
            }
            updateTools();
            updateResources();
            updatePrompts();
            updateLogs();
            updateStatus();
            logger.atDebug().log("FXML controller has been initialized");
        } catch (final Exception e) {
            logger.atError().withException(e).log("FXML controller could not be initialized");
            Fx.showErrorNotification("Model Context Protocol", "MCP UI controller initialization failed");
        }
    }

    private void initButtonIcons() {
        clearLogsButton.setGraphic(createIcon("/graphic/icons/clear.png"));
        refreshLogsButton.setGraphic(createIcon("/graphic/icons/refresh.png"));
        configInfoButton.setGraphic(createIcon("/graphic/icons/about.png"));
    }

    private void initToolsTable() {
        final var nestedLoader = new FXMLLoader();
        nestedLoader.setLocation(bundleContext.getBundle().getResource("/fxml/expander-column-content.fxml"));
        nestedLoader.setControllerFactory(c -> ContextInjectionFactory.make(c, eclipseContext));
        try {
            final var expandedNode = (GridPane) nestedLoader.load();
            final var controller   = (ToolDetailsFxController) nestedLoader.getController();

            final var expanderColumn = new TableRowExpanderColumn<McpToolDTO>(current -> {
                if (previouslyExpandedTool != null && current.getValue() == previouslyExpandedTool.getValue()) {
                    return expandedNode;
                }
                if (previouslyExpandedTool != null && previouslyExpandedTool.isExpanded()) {
                    previouslyExpandedTool.toggleExpanded();
                }
                controller.initControls(current.getValue());
                previouslyExpandedTool = current;
                return expandedNode;
            });

            expanderColumn.setPrefWidth(48);
            expanderColumn.setMaxWidth(48);
            expanderColumn.setMinWidth(48);

            nameColumn.setCellValueFactory(cellData -> cellData.getValue().nameProperty());
            descriptionColumn.setCellValueFactory(cellData -> cellData.getValue().descriptionProperty());

            threadSync.asyncExec(() -> {
                toolsTable.getColumns().add(0, expanderColumn);
                toolsTable.setItems(tools);
                TableFilter.forTableView(toolsTable).lazy(true).apply();
                threadSync.asyncExec(() -> {
                    toolsTable.getSortOrder().add(nameColumn);
                    toolsTable.sort();
                });
            });
        } catch (final IOException e) {
            logger.atError().withException(e).log("Cannot load tools expander FXML");
        }
    }

    private void initResourcesTable() {
        final var nestedLoader = new FXMLLoader();
        nestedLoader.setLocation(bundleContext.getBundle().getResource("/fxml/resource-expander-column-content.fxml"));
        nestedLoader.setControllerFactory(c -> ContextInjectionFactory.make(c, eclipseContext));
        try {
            final var expandedNode = (GridPane) nestedLoader.load();
            final var controller   = (ResourceDetailsFxController) nestedLoader.getController();

            final var expanderColumn = new TableRowExpanderColumn<McpResourceFxDTO>(current -> {
                if (previouslyExpandedResource != null && current.getValue() == previouslyExpandedResource.getValue()) {
                    return expandedNode;
                }
                if (previouslyExpandedResource != null && previouslyExpandedResource.isExpanded()) {
                    previouslyExpandedResource.toggleExpanded();
                }
                controller.initControls(current.getValue());
                previouslyExpandedResource = current;
                return expandedNode;
            });

            expanderColumn.setPrefWidth(48);
            expanderColumn.setMaxWidth(48);
            expanderColumn.setMinWidth(48);

            resourceUriColumn.setCellValueFactory(cellData -> cellData.getValue().uriProperty());
            resourceKindColumn.setCellValueFactory(cellData -> cellData.getValue().kindProperty());
            resourceMimeTypeColumn.setCellValueFactory(cellData -> cellData.getValue().mimeTypeProperty());
            resourceDescriptionColumn.setCellValueFactory(cellData -> cellData.getValue().descriptionProperty());

            threadSync.asyncExec(() -> {
                resourcesTable.getColumns().add(0, expanderColumn);
                resourcesTable.setItems(resources);
                TableFilter.forTableView(resourcesTable).lazy(true).apply();
            });
        } catch (final IOException e) {
            logger.atError().withException(e).log("Cannot load resources expander FXML");
        }
    }

    private void initPromptsTable() {
        final var nestedLoader = new FXMLLoader();
        nestedLoader.setLocation(bundleContext.getBundle().getResource("/fxml/prompt-expander-column-content.fxml"));
        nestedLoader.setControllerFactory(c -> ContextInjectionFactory.make(c, eclipseContext));
        try {
            final var expandedNode = (GridPane) nestedLoader.load();
            final var controller   = (PromptDetailsFxController) nestedLoader.getController();

            final var expanderColumn = new TableRowExpanderColumn<McpPromptFxDTO>(current -> {
                if (previouslyExpandedPrompt != null && current.getValue() == previouslyExpandedPrompt.getValue()) {
                    return expandedNode;
                }
                if (previouslyExpandedPrompt != null && previouslyExpandedPrompt.isExpanded()) {
                    previouslyExpandedPrompt.toggleExpanded();
                }
                controller.initControls(current.getValue());
                previouslyExpandedPrompt = current;
                return expandedNode;
            });

            expanderColumn.setPrefWidth(48);
            expanderColumn.setMaxWidth(48);
            expanderColumn.setMinWidth(48);

            promptNameColumn.setCellValueFactory(cellData -> cellData.getValue().nameProperty());
            promptArgumentsColumn.setCellValueFactory(cellData -> cellData.getValue().argumentsSummaryProperty());
            promptDescriptionColumn.setCellValueFactory(cellData -> cellData.getValue().descriptionProperty());

            threadSync.asyncExec(() -> {
                promptsTable.getColumns().add(0, expanderColumn);
                promptsTable.setItems(prompts);
                TableFilter.forTableView(promptsTable).lazy(true).apply();
                threadSync.asyncExec(() -> {
                    promptsTable.getSortOrder().add(promptNameColumn);
                    promptsTable.sort();
                });
            });
        } catch (final IOException e) {
            logger.atError().withException(e).log("Cannot load prompts expander FXML");
        }
    }

    private void initLogsTable() {
        final var nestedLoader = new FXMLLoader();
        nestedLoader.setLocation(bundleContext.getBundle().getResource("/fxml/log-expander-column-content.fxml"));
        nestedLoader.setControllerFactory(c -> ContextInjectionFactory.make(c, eclipseContext));
        try {
            final var expandedNode = (GridPane) nestedLoader.load();
            final var controller   = (LogDetailsFxController) nestedLoader.getController();

            final var expanderColumn = new TableRowExpanderColumn<McpLogDTO>(current -> {
                if (previouslyExpandedLog != null && current.getValue() == previouslyExpandedLog.getValue()) {
                    return expandedNode;
                }
                if (previouslyExpandedLog != null && previouslyExpandedLog.isExpanded()) {
                    previouslyExpandedLog.toggleExpanded();
                }
                controller.initControls(current.getValue());
                previouslyExpandedLog = current;
                return expandedNode;
            });

            expanderColumn.setPrefWidth(48);
            expanderColumn.setMaxWidth(48);
            expanderColumn.setMinWidth(48);

            timestampColumn
                    .setCellValueFactory(cellData -> Fx.formatTime(cellData.getValue().timestampProperty().get()));
            typeColumn.setCellValueFactory(cellData -> cellData.getValue().typeProperty());

            threadSync.asyncExec(() -> {
                logsTable.getColumns().add(0, expanderColumn);
                logsTable.setItems(logs);
                TableFilter.forTableView(logsTable).lazy(true).apply();
                threadSync.asyncExec(() -> {
                    timestampColumn.setSortType(TableColumn.SortType.DESCENDING);
                    logsTable.getSortOrder().add(timestampColumn);
                    logsTable.sort();
                });
            });
        } catch (final IOException e) {
            logger.atError().withException(e).log("Cannot load logs expander FXML");
        }
    }

    private void updateTools() {
        if (mcpDataProvider == null) {
            return;
        }
        final var registeredTools = mcpDataProvider.tools();
        final var newTools        = registeredTools.stream()
                .map(tool -> new McpToolDTO(tool.name, tool.description, gson.toJson(tool.inputSchema))).toList();

        toolsTable.getSelectionModel().clearSelection();
        tools.clear();
        tools.addAll(newTools);
    }

    private void updateResources() {
        if (mcpDataProvider == null) {
            return;
        }
        final var registeredResources = mcpDataProvider.resources();
        final var newResources        = registeredResources.stream().map(McpResourceFxDTO::new).toList();

        resourcesTable.getSelectionModel().clearSelection();
        resources.clear();
        resources.addAll(newResources);
    }

    private void updatePrompts() {
        if (mcpDataProvider == null) {
            return;
        }
        final var registeredPrompts = mcpDataProvider.prompts();
        final var newPrompts        = registeredPrompts.stream()
                .map(prompt -> new McpPromptFxDTO(prompt,
                        gson.toJson(prompt.arguments != null ? prompt.arguments : List.of())))
                .toList();

        promptsTable.getSelectionModel().clearSelection();
        prompts.clear();
        prompts.addAll(newPrompts);
    }

    private void updateLogs() {
        if (mcpDataProvider == null) {
            return;
        }
        final var serverLogs = mcpDataProvider.logs();
        final var newLogs    = serverLogs.stream().map(McpLogDTO::new).toList();

        logsTable.getSelectionModel().clearSelection();
        logs.clear();
        logs.addAll(newLogs);
    }

    private void updateStatus() {
        final var isStarted = Boolean.getBoolean("is_started_mcp");
        if (isStarted) {
            final var authSuffix = fxMcpServer != null && fxMcpServer.isAuthEnabled() ? " (Auth: Bearer)" : "";
            statusLabel.setText("Status: RUNNING" + authSuffix);
            statusLabel.setStyle("-fx-text-fill: green; -fx-font-weight: bold;");
            actionButton.setText("Stop MCP Server");
            actionButton.setGraphic(createIcon("/graphic/icons/stop.png"));
            actionButton.setOnAction(_ -> stopServer());
            authTokenField.setDisable(true);
            generateTokenButton.setDisable(true);
            refreshLogsButton.setDisable(false);
            clearLogsButton.setDisable(false);
        } else {
            statusLabel.setText("Status: STOPPED");
            statusLabel.setStyle("-fx-text-fill: red; -fx-font-weight: bold;");
            actionButton.setText("Start MCP Server");
            actionButton.setGraphic(createIcon("/graphic/icons/start.png"));
            actionButton.setOnAction(_ -> startServer());
            authTokenField.setDisable(false);
            generateTokenButton.setDisable(false);
            refreshLogsButton.setDisable(true);
            clearLogsButton.setDisable(true);
        }
    }

    private void startServer() {
        final var configuredToken = authTokenField != null ? authTokenField.getText() : null;
        executor.runAsync(() -> {
            try {
                fxMcpServer.setAuthToken(configuredToken);
                fxMcpServer.start();
                System.setProperty("is_started_mcp", "true");
                threadSync.asyncExec(() -> {
                    updateStatus();
                    Fx.showSuccessNotification("Model Context Protocol", "MCP server has been started");
                });
            } catch (final Exception e) {
                logger.atError().withException(e).log("Failed to start MCP server");
                System.setProperty("is_started_mcp", "false"); // Ensure status is correct
                threadSync.asyncExec(() -> {
                    updateStatus();
                    Fx.showErrorNotification("Model Context Protocol", "Failed to start MCP server: " + e.getMessage());
                });
            }
        });
    }

    @FXML
    private void generateToken() {
        final byte[] randomBytes = new byte[24];
        TOKEN_RANDOM.nextBytes(randomBytes);
        final String token = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        authTokenField.setText(token);

        final var clipboardContent = new ClipboardContent();
        clipboardContent.putString(token);
        Clipboard.getSystemClipboard().setContent(clipboardContent);

        Fx.showSuccessNotification("MCP Authentication", "Generated Bearer token and copied to clipboard");
    }

    private void stopServer() {
        executor.runAsync(() -> {
            try {
                fxMcpServer.stop();
            } catch (final Exception e) {
                logger.atError().withException(e).log("Failed to stop MCP server");
            }
            System.setProperty("is_started_mcp", "false");
            threadSync.asyncExec(() -> {
                updateStatus();
                Fx.showSuccessNotification("Model Context Protocol", "MCP server has been stopped");
            });
        });
    }

    @FXML
    private void refreshTools() {
        updateTools();
        Fx.showSuccessNotification("MCP Tools", "Tool list has been refreshed");
    }

    @FXML
    private void refreshLogs() {
        updateLogs();
        Fx.showSuccessNotification("MCP Logs", "Log list has been refreshed");
    }

    @FXML
    private void clearLogs() {
        logsTable.getSelectionModel().clearSelection();
        logs.clear();
        Fx.showSuccessNotification("MCP Logs", "Log list has been cleared");
    }

    @FXML
    private void showConfigInfo() {
        final var dialog = new McpConfigDialog();
        ContextInjectionFactory.inject(dialog, eclipseContext);
        logger.atDebug().log("Injected MCP config dialog to eclipse context");

        final int     port        = fxMcpServer != null ? fxMcpServer.getPort() : 8080;
        final boolean hasUiToken  = authTokenField != null && authTokenField.getText() != null
                && !authTokenField.getText().isBlank();
        final boolean authEnabled = (fxMcpServer != null && fxMcpServer.isAuthEnabled()) || hasUiToken;
        dialog.init(port, authEnabled);
        dialog.showAndWait();
    }

    private ImageView createIcon(final String path) {
        final var image     = new Image(getClass().getResourceAsStream(path));
        final var imageView = new ImageView(image);
        imageView.setFitHeight(16.0);
        imageView.setFitWidth(16.0);
        imageView.setPreserveRatio(true);
        return imageView;
    }

}
