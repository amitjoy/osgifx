# OSGi.fx Console MCP Server

An [MCP (Model Context Protocol)](https://modelcontextprotocol.io/) server that connects LLMs (like Claude) to a running OSGi framework. This allows you to diagnose, monitor, and debug remote OSGi runtimes using natural language.

![MCP Server](screenshots/7.png)

## Features

* **🔍 Deep Diagnostics:** Inspect bundles, packages (including split-package detection), services, DS components, configurations, OSGi R8 Conditions, JAX-RS Whiteboard, and CDI containers.
* **🧭 Pre-Flight Impact Simulation:** Simulate downstream **Blast Radius** and **Activation Cascade** effects before stopping/starting bundles or disabling/enabling DS components.
* **🛡️ Safety & Security:** Read-only resources, dangerous Gogo command blocking, DNS-rebinding Origin validation, and optional **RFC 6750 Bearer Token Authentication**.
* **📚 MCP Resources & Prompts:** Read-only `osgifx://` runtime snapshots/templates and curated diagnostic workflow prompts.
* **📊 Real-time & Constrained-Link Monitoring:** Check heap usage, thread dumps, memory pools, flight-recorder logs, and save large diagnostic artifacts directly on remote devices.

## Getting Started

### 1. Enable the MCP Server
The MCP server is built into the **OSGi.fx** application.

1.  Launch **OSGi.fx**.
2.  Connect to your remote OSGi framework (Agent).
3.  Navigate to the **MCP** tab.
4.  *(Optional)* Enter a **Bearer Token** in the toolbar password field — or click **Generate Token** to generate a cryptographically random token and copy it to your clipboard.
5.  Click **Start MCP Server**.
    *   *Note:* The button is disabled if the agent is not connected.
6.  The server will start on port `8080` (default) or your configured port.

### 2. Server Management
*   **Start/Stop:** Use the toggle button to control the server.
    *   **Auto-Stop:** The server automatically stops if the connection to the OSGi Agent is lost.
*   **Bearer Token:** Editable while the server is stopped; when configured, the status indicator shows `Status: RUNNING (Auth: Bearer)` and **Configuration Info** includes the `Authorization` header snippet.
*   **Capability Explorer Tabs (`Tools`, `Resources`, `Prompts`):** Browse, filter, and expand every registered MCP tool (input schema), read-only `osgifx://` snapshot/URI template, and diagnostic prompt (`/slash` command + arguments).
*   **Logs:**
    *   **Refresh Logs:** Updates the JSON-RPC request/response log view (only enabled when server is running).
    *   **Clear Logs:** Clears the current log view.

### 3. Client Configuration (Streamable HTTP & SSE)

Configure your MCP client (e.g., Claude Desktop, Claude Code, Cursor, Windsurf, VS Code) to connect to the OSGi.fx MCP server.

**Recommended Configuration (Streamable HTTP):**
Streamable HTTP is the current MCP standard transport (2025-03-26+). It uses a single endpoint for both streaming and messages. Include the `headers` block if you enabled a Bearer token:

```json
{
  "mcpServers": {
    "osgifx": {
      "serverUrl": "http://localhost:8080/mcp",
      "type": "sse",
      "headers": {
        "Authorization": "Bearer <YOUR_BEARER_TOKEN>"
      },
      "disabled": false
    }
  }
}
```

**Fallback Configuration (Traditional SSE):**
Traditional SSE uses separate endpoints for the stream (`/sse`) and messages (`/messages`). Use this if your client does not yet support Streamable HTTP.

```json
{
  "mcpServers": {
    "osgifx": {
      "serverUrl": "http://localhost:8080/sse",
      "type": "sse",
      "disabled": false
    }
  }
}
```

### 4. Protocol Compatibility

The OSGi.fx MCP Server actively negotiates the Model Context Protocol version during initialization.

*   **Latest Supported Version:** `2025-11-25` (Full support for the latest MCP specification).
*   **Widely Supported Version:** `2025-03-26` (Ensures compatibility with most modern AI clients).
*   **Backward Compatibility:** `2024-11-05` is fully supported for older clients.

Clients requesting unsupported versions will be offered `2025-11-25` as the fallback negotiated version.

### 5. Security

The MCP server implements the following security measures per the MCP specification:

*   **Optional Bearer Token Authentication (RFC 6750):** When an `authToken` is configured (via the MCP UI tab or OSGi ConfigAdmin PID `com.osgifx.console.mcp.provider.McpHttpServer`), every non-`OPTIONS` HTTP request to `/mcp`, `/sse`, and `/messages` must present `Authorization: Bearer <token>`. Tokens are verified using constant-time SHA-256 digest comparison (`MessageDigest.isEqual`); unauthorized requests receive HTTP `401` with `WWW-Authenticate: Bearer realm="OSGi.fx MCP Server"`, and rotating the token immediately evicts active SSE sessions.
*   **Origin Validation:** All incoming HTTP requests are validated against a localhost allowlist (`localhost`, `127.0.0.1`, `[::1]`) to prevent DNS rebinding attacks. Requests from untrusted origins are rejected with HTTP 403.
*   **CORS:** Cross-Origin Resource Sharing headers are set with the validated origin (not a wildcard), and `Access-Control-Expose-Headers` is configured so clients can read `MCP-Protocol-Version`, `Mcp-Session-Id`, and `WWW-Authenticate` headers.
*   **Protocol Version Enforcement:** Requests with an unsupported `MCP-Protocol-Version` header (outside of initialization) are rejected with HTTP 400.
*   **Session Management:** Session IDs are generated as cryptographically random UUIDs and reflected in `Mcp-Session-Id` headers.

## Available Tools (59 Tools)

| Tool Name | Description |
| --- | --- |
| **`list_bundles`** | Lists all installed OSGi bundles with state, version, and ID. |
| **`list_packages`** | Lists all exported and imported packages across bundles, including split/duplicate-export detection (`duplicatesOnly=true`). |
| **`list_services`** | Lists all registered services and their properties. |
| **`list_components`** | Lists Declarative Services (DS) components and their satisfaction state. |
| **`list_conditions`** | Lists all OSGi R8 Conditions (`ACTIVE`, `MISSING`, `MOCKED`) along with satisfied/unsatisfied DS components. |
| **`inject_mock_condition`** | Injects a mock OSGi R8 Condition service (auto-extracting equality properties from LDAP target filters) to satisfy waiting DS components. |
| **`revoke_mock_condition`** | Revokes a previously injected mock OSGi R8 Condition by identifier. |
| **`list_configurations`** | Lists OSGi Configuration Admin configurations (PIDs). |
| **`update_configuration`** | Updates or creates an OSGi singleton configuration (`pid` & `properties`). |
| **`create_factory_configuration`** | Creates a new OSGi Factory Configuration instance (`factoryPid` & `properties`). |
| **`delete_configuration`** | Deletes an OSGi configuration by PID. |
| **`analyze_blast_radius`** | Pre-flight impact simulation before stopping/uninstalling a bundle or disabling a DS component (`STALE_WIRING`, `SERVICE_UNBIND`, `DEACTIVATION`). |
| **`analyze_activation_cascade`** | Pre-flight impact simulation before starting a bundle or enabling a DS component (`ACTIVATION`, `SATISFACTION`, `DEPENDENCY`). |
| **`get_runtime_capabilities`** | Lists live availability of optional OSGi compendium features (`SCR`, `ConfigAdmin`, `HttpService`, `JAX-RS`, `CDI`, `Condition`, `HealthCheck`, `RSA`, `JMX`, etc.). |
| **`list_http_components`** | Lists registered Servlets, Filters, and Resources (HttpService / HTTP Whiteboard). |
| **`list_jaxrs_components`** | Lists registered OSGi JAX-RS Whiteboard applications, resources, extensions, and failed components. |
| **`list_cdi_containers`** | Lists OSGi CDI containers, components, extensions, and configurations. |
| **`list_remote_services`** | Lists OSGi Remote Services Admin endpoints (exports and imports). Filter by direction. |
| **`list_threads`** | Lists JVM threads with states (use for deadlock detection). |
| **`capture_thread_dump`** | Captures a full `jstack`-style JVM thread dump (or saves `.tdump.gz` on the remote device via optional `outputPath`). |
| **`get_system_properties`** | Retrieves Java System Properties (e.g., `java.version`) and Framework properties. |
| **`get_heap_usage`** | Returns current JVM heap memory statistics. |
| **`check_memory_usage`** | Detailed breakdown of Heap, Non-Heap, and Memory Pools. |
| **`estimate_diagnostic_sizes`** | Estimates byte sizes of heap dumps, runtime snapshots, and thread dumps before transferring over constrained links. |
| **`capture_heap_dump`** | Captures an HPROF heap dump (supports optional remote `outputPath` on the target device, or returns Base64 bytes). |
| **`capture_snapshot_locally`** | Saves a full OSGi.fx runtime JSON snapshot directly on the remote agent filesystem at `outputPath`. |
| **`fetch_log_snapshot`** | Retrieves binary flight-recorder system logs by time range or count. |
| **`analyze_classloader_leaks`** | (Heavy Operation) Analyzes the heap for potential bundle classloader leaks. |
| **`list_health_checks`** | Lists the status of all registered Health Checks (Felix HC). |
| **`run_health_checks`** | Executes Felix Health Checks by tag or name. |
| **`list_gogo_commands`** | Lists all available Gogo shell commands across all scopes. |
| **`run_gogo_command`** | Executes raw Gogo shell commands (state-changing commands are blocked). |
| **`ping_agent`** | Verifies connectivity to the remote OSGi agent. |
| **`read_dmt_node`** | Reads values and metadata from a specific Device Management Tree (DMT) node URI. |
| **`update_dmt_node`** | Updates the value of a DMT leaf node (`uri`, `value`, `format`). |
| **`list_user_admin_roles`** | Lists all configured user roles and permissions from the UserAdmin service. |
| **`create_user_admin_role`** | Creates a new `USER` or `GROUP` role in OSGi UserAdmin. |
| **`update_user_admin_role`** | Updates properties, credentials, or group members on an existing UserAdmin role. |
| **`remove_user_admin_role`** | Removes an existing role from OSGi UserAdmin. |
| **`run_garbage_collection`** | Triggers a `System.gc()` on the remote JVM. |
| **`start_bundle`** | Starts the bundle with the specified ID. |
| **`stop_bundle`** | Stops the bundle with the specified ID. |
| **`install_bundle`** | Installs a bundle from a URL. Returns Bundle ID. |
| **`uninstall_bundle`** | Uninstalls the bundle with the specified ID. |
| **`refresh_packages`** | Refreshes the framework wiring (package refresh). |
| **`get_bundle_headers`** | Retrieves the manifest headers for a specific bundle ID. |
| **`get_bundle_revisions`** | Retrieves detailed revision info (wiring/capabilities) for a bundle. |
| **`find_bundle_entries`** | Finds files strictly inside the bundle (and its attached fragments). |
| **`list_bundle_resources`** | Finds resources in the bundle's classpath (includes imports). |
| **`get_bundle_data_file`** | Retrieves the content of a file from a bundle's persistent storage area. |
| **`enable_component`** | Enables a Declarative Services (DS) component by name. |
| **`disable_component`** | Disables a Declarative Services (DS) component by name. |
| **`get_component_details`** | Retrieves detailed information for a specific component. |
| **`send_event`** | Sends an OSGi event to a topic. |
| **`get_logger_contexts`** | Lists the Logger Context configuration for bundles, showing effective log levels. |
| **`update_logger_context`** | Updates Logger Context log levels for a bundle. |
| **`execute_agent_extension`** | Executes a named Agent Extension with a context map. |
| **`get_framework_info`** | Retrieves the full OSGi Core Framework DTO, providing a hierarchical view of the system state. |
| **`decompile_class`** | Decompiles a Java class from a remote OSGi bundle, returning its source code. |

## Available MCP Resources (`resources/list`, `resources/templates/list`, `resources/read`)

### Static Snapshot Resources (18)

| URI | MIME Type | Description |
| --- | --- | --- |
| **`osgifx://bundles`** | `application/json` | All installed OSGi bundles (ID, symbolic name, version, state, wirings, services). |
| **`osgifx://packages`** | `application/json` | All exported and imported Java packages across bundles, with exporter/importer lists and `isDuplicateExport` flags. |
| **`osgifx://components`** | `application/json` | All SCR Declarative Services components and satisfaction states. |
| **`osgifx://services`** | `application/json` | All services registered in the OSGi Service Registry. |
| **`osgifx://configurations`** | `application/json` | All Configuration Admin PIDs, properties, and metatype descriptors. |
| **`osgifx://conditions`** | `application/json` | All OSGi R8 Conditions (`ACTIVE`, `MISSING`, `MOCKED`) and dependent DS components. |
| **`osgifx://properties`** | `application/json` | All OSGi Framework and JVM System properties. |
| **`osgifx://threads`** | `application/json` | Live JVM threads, thread states, priorities, and deadlock flags. |
| **`osgifx://http`** | `application/json` | Registered HTTP Service / HTTP Whiteboard servlets, resources, filters, and error pages. |
| **`osgifx://jaxrs`** | `application/json` | Registered OSGi JAX-RS Whiteboard applications, resources, extensions, and failed components. |
| **`osgifx://cdi`** | `application/json` | OSGi CDI containers, components, extensions, and configurations. |
| **`osgifx://rsa`** | `application/json` | Imported and exported OSGi Remote Service Admin (RSA) endpoints. |
| **`osgifx://healthchecks`** | `application/json` | Registered Apache Felix Health Check descriptors (metadata only; does not execute checks). |
| **`osgifx://loggers`** | `application/json` | OSGi R7 Bundle Logger Contexts and effective log levels. |
| **`osgifx://roles`** | `application/json` | Configured OSGi UserAdmin users, groups, and properties. |
| **`osgifx://memory`** | `application/json` | JVM memory statistics, heap/non-heap usage, and memory pools. |
| **`osgifx://capabilities`** | `application/json` | Availability summary of optional OSGi compendium specs on the connected runtime. |
| **`osgifx://logs`** | `application/json` | Recent OSGi log entries decoded from the agent's binary flight-recorder ring buffer. |

### Focused Single-Item URI Templates (7)

| URI Template | MIME Type | Description |
| --- | --- | --- |
| **`osgifx://bundles/{bundleId}`** | `application/json` | Detailed bundle descriptor and wiring revisions for a specific `bundleId`. |
| **`osgifx://packages/{packageName}`** | `application/json` | Exported versions, `isDuplicateExport` flag, and exporter/importer bundles for `packageName`. |
| **`osgifx://components/{name}`** | `application/json` | Detailed DS component configuration(s) matching `name`. |
| **`osgifx://services/{serviceId}`** | `application/json` | Service descriptor, properties, registering bundle, and consumer bundles for `serviceId`. |
| **`osgifx://configurations/{pid}`** | `application/json` | Configuration matching exact `pid`, or all factory instances matching `factoryPid`. |
| **`osgifx://conditions/{identifier}`** | `application/json` | OSGi R8 Condition state and dependent components (accepts `(osgi.condition.id=...)` or bare ID). |
| **`osgifx://properties/{name}`** | `application/json` | Single OSGi Framework or JVM System property matching `name`. |

## Available MCP Prompts (`prompts/list`, `prompts/get`)

| Prompt Name | Arguments | Description |
| --- | --- | --- |
| **`diagnose_unsatisfied_components`** | `componentName` *(optional)* | Root-cause workflow checking unsatisfied DS references, missing R8 conditions, ConfigAdmin PIDs, and provider bundles. |
| **`assess_change_impact`** | `targetType` *(required)*, `target` *(required)*, `action` *(optional)* | Pre-flight safety workflow running `analyze_blast_radius` / `analyze_activation_cascade` before mutating runtime state. |
| **`runtime_health_triage`** | `focusArea` *(optional)* | End-to-end health audit covering runtime capabilities, unresolved bundles, duplicate package exports, DS components, health checks, and error logs. |
| **`investigate_memory_and_leaks`** | *(none)* | Guided workflow for heap/non-heap pressure, thread contention/deadlocks, and classloader leak detection. |

## System Prompt / Guiding Principles

When configuring your LLM (e.g., Claude), provide these principles to ensure safe and effective operation:

```markdown
### Guiding Principles

1.  **Diagnostic First:** Inspect read-only resources (`osgifx://bundles`, `osgifx://components`, `osgifx://conditions`) *before* attempting to change runtime state.
2.  **Pre-Flight Impact Check:** Run `analyze_blast_radius` before stopping/uninstalling bundles or disabling DS components, and `analyze_activation_cascade` before starting/enabling them.
3.  **Action Confirmation:** Explain what you plan to do and any blast-radius findings before invoking state-changing tools.
4.  **Terminology Precision:**
    * **"Properties"**: Java System & Framework Properties.
    * **"Configurations"**: OSGi Config Admin (PIDs & Factory PIDs).
```

## Safety Constraints

*   **Restricted Commands:** State-changing Gogo commands (e.g., `stop`, `uninstall`, `update`) are **blocked** in `run_gogo_command` to encourage using the dedicated tools (`stop_bundle`).
*   **Large Diagnostic Artifacts:** On constrained or MQTT links, run `estimate_diagnostic_sizes` first and pass a remote `outputPath` to `capture_heap_dump`, `capture_thread_dump`, or `capture_snapshot_locally` instead of streaming large binary blobs over RPC.

## Spec Compliance Notes

*   **JSON-RPC Batching:** The server supports JSON-RPC batch requests (arrays of requests/notifications) as required by the `2025-03-26` specification.
*   **Cursor Pagination:** `tools/list`, `resources/list`, `resources/templates/list`, and `prompts/list` support cursor-based pagination (page size of 50).
*   **SSE Event IDs:** All Server-Sent Events include unique `id:` fields to support client reconnection and stream resumability.
*   **Capability Declaration:** The server declares `tools`, `resources`, and `prompts` (with `listChanged` notifications) during `initialize`.

## Troubleshooting

**"Agent is not connected"**
Ensure the OSGi Agent bundle is installed and running on the target framework and that the supervisor is configured to connect to the correct host/port.

**"Tool execution timed out"**
Heavy operations like `analyze_classloader_leaks` or `capture_heap_dump` may take time. Ask the model to wait or try again.
