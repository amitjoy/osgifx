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
package com.osgifx.console.supervisor.snapshot;

import static com.osgifx.console.supervisor.snapshot.SnapshotAgent.PID;

import java.io.FileReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.fx.core.ExceptionUtils;
import org.osgi.framework.dto.BundleDTO;
import org.osgi.framework.wiring.dto.BundleRevisionDTO;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.ConfigValue;
import com.osgifx.console.agent.dto.DmtDataType;
import com.osgifx.console.agent.dto.RuntimeDTO;
import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.agent.dto.XBundleLoggerContextDTO;
import com.osgifx.console.agent.dto.XCdiContainerDTO;
import com.osgifx.console.agent.dto.XComponentDTO;
import com.osgifx.console.agent.dto.XConditionDTO;
import com.osgifx.console.agent.dto.XConfigurationDTO;
import com.osgifx.console.agent.dto.XDmtNodeDTO;
import com.osgifx.console.agent.dto.XHealthCheckDTO;
import com.osgifx.console.agent.dto.XHealthCheckResultDTO;
import com.osgifx.console.agent.dto.XHeapUsageDTO;
import com.osgifx.console.agent.dto.XHttpComponentDTO;
import com.osgifx.console.agent.dto.XJaxRsComponentDTO;
import com.osgifx.console.agent.dto.XMemoryInfoDTO;
import com.osgifx.console.agent.dto.XPropertyDTO;
import com.osgifx.console.agent.dto.XResultDTO;
import com.osgifx.console.agent.dto.XRoleDTO;
import com.osgifx.console.agent.dto.XRoleDTO.Type;
import com.osgifx.console.agent.dto.XRuntimeCapabilityDTO;
import com.osgifx.console.agent.dto.XServiceDTO;
import com.osgifx.console.agent.dto.XThreadDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.Lz4Codec;
import com.osgifx.console.dto.SnapshotDTO;

@Component(service = { SnapshotAgent.class, Agent.class }, configurationPid = PID)
public final class SnapshotAgent implements Agent {

    public static final String PID = "com.osgifx.console.snapshot";

    @interface Configuration {
        String location();
    }

    private volatile SnapshotDTO snapshotDTO;
    private final BinaryCodec    codec = new BinaryCodec();

    @Activate
    @Modified
    void init(final Configuration configuration) {
        if (configuration == null || configuration.location() == null || configuration.location().isBlank()) {
            snapshotDTO = null;
            return;
        }
        // using gson as a field variable in a component seems very luring but it leads to classloader leaks
        final var gson = new Gson();
        try (final var fileReader = new FileReader(configuration.location(), StandardCharsets.UTF_8);
                final var reader = new JsonReader(fileReader)) {
            snapshotDTO = gson.fromJson(reader, SnapshotDTO.class);
        } catch (final Exception e) {
            throw ExceptionUtils.wrap(e);
        }
    }

    @Override
    public BundleDTO installWithData(final String location, final byte[] data, final int startLevel) throws Exception {
        return null;
    }

    @Override
    public XResultDTO installWithMultipleData(final Collection<byte[]> data, final int startLevel) {
        return null;
    }

    @Override
    public BundleDTO installFromURL(final String location, final String url) throws Exception {
        return null;
    }

    @Override
    public String start(final long... id) throws Exception {
        return null;
    }

    @Override
    public String stop(final long... id) throws Exception {
        return null;
    }

    @Override
    public String uninstall(final long... id) throws Exception {
        return null;
    }

    @Override
    public List<BundleRevisionDTO> getBundleRevisons(final long... bundleId) throws Exception {
        return Collections.emptyList();
    }

    @Override
    public String getBundleDataFile(final long id, final String fileName) throws Exception {
        return null;
    }

    @Override
    public boolean redirect(final int port) throws Exception {
        return false;
    }

    @Override
    public boolean stdin(final String s) throws Exception {
        return false;
    }

    @Override
    public String execGogoCommand(final String command) throws Exception {
        return null;
    }

    @Override
    public String execCliCommand(final String command) {
        return null;
    }

    @Override
    public void disconnect() throws Exception {
        // nothing to do
    }

    @Override
    public boolean ping() {
        return true;
    }

    @Override
    public void refresh() throws InterruptedException {
        // nothing to do
    }

    @Override
    public List<String> findBundleEntries(final long bundleId,
                                          final String path,
                                          final String pattern,
                                          final boolean recursive) {
        return Collections.emptyList();
    }

    @Override
    public List<String> listBundleResources(final long bundleId,
                                            final String path,
                                            final String pattern,
                                            final int options) {
        return Collections.emptyList();
    }

    @Override
    public byte[] getBundleEntryBytes(final long bundleId, final String path) throws Exception {
        return null;
    }

    @Override
    public byte[] getBundleResourceBytes(final long bundleId, final String path) throws Exception {
        return null;
    }

    @Override
    public List<XBundleDTO> getAllBundles() {
        final var dto = snapshotDTO;
        return dto == null || dto.bundles == null ? Collections.emptyList() : dto.bundles;
    }

    @Override
    public List<XComponentDTO> getAllComponents() {
        final var dto = snapshotDTO;
        return dto == null || dto.components == null ? Collections.emptyList() : dto.components;
    }

    @Override
    public List<XConfigurationDTO> getAllConfigurations() {
        final var dto = snapshotDTO;
        return dto == null || dto.configurations == null ? Collections.emptyList() : dto.configurations;
    }

    @Override
    public List<XPropertyDTO> getAllProperties() {
        final var dto = snapshotDTO;
        return dto == null || dto.properties == null ? Collections.emptyList() : dto.properties;
    }

    @Override
    public List<XServiceDTO> getAllServices() {
        final var dto = snapshotDTO;
        return dto == null || dto.services == null ? Collections.emptyList() : dto.services;
    }

    @Override
    public List<XThreadDTO> getAllThreads() {
        final var dto = snapshotDTO;
        return dto == null || dto.threads == null ? Collections.emptyList() : dto.threads;
    }

    @Override
    public XDmtNodeDTO readDmtNode(final String rootURI) {
        final var dto = snapshotDTO;
        return dto == null ? null : dto.dmtNodes;
    }

    @Override
    public XResultDTO updateDmtNode(final String uri, final Object value, final DmtDataType format) {
        return null;
    }

    @Override
    public XResultDTO updateBundleLoggerContext(final String bsn, final Map<String, String> logLevels) {
        return null;
    }

    @Override
    public XResultDTO enableComponentByName(final String name) {
        return null;
    }

    @Override
    public XResultDTO enableComponentById(final long id) {
        return null;
    }

    @Override
    public XResultDTO disableComponentByName(final String name) {
        return null;
    }

    @Override
    public XResultDTO disableComponentById(final long id) {
        return null;
    }

    @Override
    public Map<String, XResultDTO> createOrUpdateConfigurations(final Map<String, Map<String, Object>> configurations) {
        return Collections.emptyMap();
    }

    @Override
    public XResultDTO createOrUpdateConfiguration(final String pid, final List<ConfigValue> newProperties) {
        return null;
    }

    @Override
    public XResultDTO deleteConfiguration(final String pid) {
        return null;
    }

    @Override
    public XResultDTO createFactoryConfiguration(final String factoryPid, final List<ConfigValue> newProperties) {
        return null;
    }

    @Override
    public XResultDTO sendEvent(final String topic, final List<ConfigValue> properties) {
        return null;
    }

    @Override
    public XResultDTO postEvent(final String topic, final List<ConfigValue> properties) {
        return null;
    }

    @Override
    public XMemoryInfoDTO getMemoryInfo() {
        final var dto = snapshotDTO;
        return dto == null ? null : dto.memoryInfo;
    }

    @Override
    public Set<String> getGogoCommands() {
        return Collections.emptySet();
    }

    @Override
    public XResultDTO createRole(final String name, final Type type) {
        return null;
    }

    @Override
    public XResultDTO updateRole(final XRoleDTO dto) {
        return null;
    }

    @Override
    public XResultDTO removeRole(final String name) {
        return null;
    }

    @Override
    public List<XRoleDTO> getAllRoles() {
        final var dto = snapshotDTO;
        return dto == null || dto.roles == null ? Collections.emptyList() : dto.roles;
    }

    @Override
    public List<XHealthCheckDTO> getAllHealthChecks() {
        final var dto = snapshotDTO;
        return dto == null || dto.healthChecks == null ? Collections.emptyList() : dto.healthChecks;
    }

    @Override
    public List<XHealthCheckResultDTO> executeHealthChecks(final List<String> tags, final List<String> names) {
        return Collections.emptyList();
    }

    @Override
    public Map<String, Object> executeExtension(final String name, final Map<String, Object> context) {
        return Collections.emptyMap();
    }

    @Override
    public Set<XBundleDTO> getClassloaderLeaks() {
        final var dto = snapshotDTO;
        return dto == null || dto.classloaderLeaks == null ? Collections.emptySet() : dto.classloaderLeaks;
    }

    @Override
    public List<XHttpComponentDTO> getHttpComponents() {
        final var dto = snapshotDTO;
        return dto == null || dto.httpComponents == null ? Collections.emptyList() : dto.httpComponents;
    }

    @Override
    public List<XJaxRsComponentDTO> getJaxRsComponents() {
        final var dto = snapshotDTO;
        return dto == null || dto.jaxRsComponents == null ? Collections.emptyList() : dto.jaxRsComponents;
    }

    @Override
    public List<XCdiContainerDTO> getCdiContainers() {
        final var dto = snapshotDTO;
        return dto == null || dto.cdiContainers == null ? Collections.emptyList() : dto.cdiContainers;
    }

    @Override
    public List<XBundleLoggerContextDTO> getBundleLoggerContexts() {
        final var dto = snapshotDTO;
        return dto == null || dto.bundleLoggerContexts == null ? Collections.emptyList() : dto.bundleLoggerContexts;
    }

    @Override
    public XHeapUsageDTO getHeapUsage() {
        final var dto = snapshotDTO;
        return dto == null ? null : dto.heapUsage;
    }

    @Override
    public RuntimeDTO getRuntimeDTO() {
        final var dto = snapshotDTO;
        return dto == null ? null : dto.runtime;
    }

    @Override
    public byte[] heapdump() throws Exception {
        return null;
    }

    @Override
    public byte[] threadDump() throws Exception {
        return null;
    }

    @Override
    public void gc() {
        // nothing to do
    }

    @Override
    public byte[] getLogSnapshot(int count) {
        return new byte[0];
    }

    @Override
    public byte[] getLogSnapshot(long fromTime, long toTime) {
        return new byte[0];
    }

    @Override
    public boolean isReceivingLogEnabled() {
        return false;
    }

    @Override
    public void enableReceivingLog() {
        // nothing to do
    }

    @Override
    public void disableReceivingLog() {
        // nothing to do
    }

    @Override
    public boolean isReceivingEventEnabled() {
        return false;
    }

    @Override
    public void enableReceivingEvent() {
        // nothing to do
    }

    @Override
    public void disableReceivingEvent() {
        // nothing to do
    }

    @Override
    public long estimateHeapdumpSize() {
        return 0L;
    }

    @Override
    public long estimateThreadDumpSize() {
        return 0L;
    }

    @Override
    public String createHeapdumpLocally(final String outputPath) throws Exception {
        return null;
    }

    @Override
    public long estimateSnapshotSize() {
        return 0L;
    }

    @Override
    public String createSnapshotLocally(final String outputPath) throws Exception {
        return null;
    }

    @Override
    public String createThreadDumpLocally(String outputPath) throws Exception {
        return null;
    }

    @Override
    public List<XRuntimeCapabilityDTO> getRuntimeCapabilities() {
        final var dto = snapshotDTO;
        return dto == null || dto.runtimeCapabilities == null ? Collections.emptyList() : dto.runtimeCapabilities;
    }

    @Override
    public List<XConditionDTO> getAllConditions() {
        final var dto = snapshotDTO;
        return dto == null || dto.conditions == null ? Collections.emptyList() : dto.conditions;
    }

    @Override
    public XResultDTO injectMockCondition(final String identifier, final Map<String, Object> properties) {
        return null;
    }

    @Override
    public XResultDTO revokeMockCondition(final String identifier) {
        return null;
    }

    @Override
    public byte[] conditions() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.conditions);
    }

    @Override
    public byte[] bundles() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.bundles);
    }

    @Override
    public byte[] components() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.components);
    }

    @Override
    public byte[] services() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.services);
    }

    @Override
    public byte[] configurations() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.configurations);
    }

    @Override
    public byte[] properties() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.properties);
    }

    @Override
    public byte[] threads() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.threads);
    }

    @Override
    public byte[] roles() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.roles);
    }

    @Override
    public byte[] healthChecks() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.healthChecks);
    }

    @Override
    public byte[] httpComponents() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.httpComponents);
    }

    @Override
    public byte[] jaxRsComponents() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.jaxRsComponents);
    }

    @Override
    public byte[] cdiContainers() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.cdiContainers);
    }

    @Override
    public byte[] bundleLoggerContexts() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.bundleLoggerContexts);
    }

    @Override
    public byte[] runtime() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.runtime);
    }

    @Override
    public byte[] heapUsage() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.heapUsage);
    }

    @Override
    public byte[] bundle(long id) {
        final var dto = snapshotDTO;
        if (dto != null && dto.bundles != null) {
            return dto.bundles.stream().filter(b -> b.id == id).findFirst().map(this::encode).orElse(null);
        }
        return null;
    }

    @Override
    public byte[] leaks() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.classloaderLeaks);
    }

    @Override
    public byte[] runtimeCapabilities() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.runtimeCapabilities);
    }

    @Override
    public byte[] remoteServices() {
        final var dto = snapshotDTO;
        return dto == null ? new byte[0] : encode(dto.remoteServices);
    }

    private byte[] encode(Object data) {
        if (data == null) {
            return new byte[0];
        }
        try {
            final byte[] raw = codec.encode(data);
            return Lz4Codec.compressWithLength(raw);
        } catch (final Exception e) {
            return new byte[0];
        }
    }

}
