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
package com.osgifx.console.agent.admin;

import static java.util.stream.Collectors.toMap;
import static org.osgi.framework.Constants.OBJECTCLASS;
import static org.osgi.framework.Constants.SERVICE_ID;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Stream;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.dto.ServiceReferenceDTO;
import org.osgi.util.tracker.ServiceTracker;

import com.osgifx.console.agent.dto.XBundleInfoDTO;
import com.osgifx.console.agent.dto.XServiceDTO;
import com.osgifx.console.agent.rpc.codec.BinaryCodec;
import com.osgifx.console.agent.rpc.codec.SnapshotDecoder;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

@Singleton
public final class XServiceAdmin extends AbstractSnapshotAdmin<XServiceDTO> {

    private final BundleContext            context;
    private ServiceTracker<Object, Object> serviceTracker;

    @Inject
    public XServiceAdmin(final BundleContext context,
                         final BinaryCodec codec,
                         final SnapshotDecoder decoder,
                         final ScheduledExecutorService executor) {
        super(codec, decoder, executor);
        this.context = context;
    }

    public void init() {
        try {
            serviceTracker = new ServiceTracker<Object, Object>(context, context.createFilter("(objectClass=*)"),
                                                                null) {
                @Override
                public Object addingService(final ServiceReference<Object> reference) {
                    scheduleUpdate(pendingChangeCount.incrementAndGet());
                    return new Object();
                }

                @Override
                public void modifiedService(final ServiceReference<Object> reference, final Object object) {
                    scheduleUpdate(pendingChangeCount.incrementAndGet());
                }

                @Override
                public void removedService(final ServiceReference<Object> reference, final Object object) {
                    scheduleUpdate(pendingChangeCount.incrementAndGet());
                }
            };
            serviceTracker.open();
        } catch (final InvalidSyntaxException e) {
            logger.atError().msg("Error occurred while initializing service tracker").throwable(e).log();
        }
        // Trigger initial snapshot
        scheduleUpdate(pendingChangeCount.incrementAndGet());
    }

    @Override
    public void stop() {
        super.stop();
        if (serviceTracker != null) {
            serviceTracker.close();
        }
    }

    @Override
    protected List<XServiceDTO> map() throws Exception {
        final ServiceReference<?>[] allRefs = context.getAllServiceReferences(null, null);
        final List<XServiceDTO>     dtos    = new ArrayList<>(allRefs == null ? 0 : allRefs.length);

        if (allRefs != null) {
            for (final ServiceReference<?> ref : allRefs) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                if (ref.getBundle() != null) {
                    dtos.add(toDTO(ref));
                }
            }
        }
        return dtos;
    }

    private XServiceDTO toDTO(final ServiceReference<?> ref) {
        final ServiceReferenceDTO refDTO = toServiceReferenceDTO(ref);
        return toDTO(refDTO, context);
    }

    private ServiceReferenceDTO toServiceReferenceDTO(final ServiceReference<?> ref) {
        final ServiceReferenceDTO dto = new ServiceReferenceDTO();
        dto.id     = (Long) ref.getProperty(SERVICE_ID);
        dto.bundle = ref.getBundle().getBundleId();

        final String[] keys = ref.getPropertyKeys();
        dto.properties = new HashMap<>((int) (keys.length / 0.75f) + 1);
        for (final String key : keys) {
            dto.properties.put(key, ref.getProperty(key));
        }

        final Bundle[] usingBundles = ref.getUsingBundles();
        if (usingBundles != null) {
            dto.usingBundles = Stream.of(usingBundles).mapToLong(Bundle::getBundleId).toArray();
        } else {
            dto.usingBundles = new long[0];
        }
        return dto;
    }

    private XServiceDTO toDTO(final ServiceReferenceDTO refDTO, final BundleContext context) {
        final XServiceDTO dto = new XServiceDTO();

        final XBundleInfoDTO bundleInfo = new XBundleInfoDTO();
        bundleInfo.id           = refDTO.bundle;
        bundleInfo.symbolicName = bsn(refDTO.bundle, context);

        dto.id                = refDTO.id;
        dto.bundleId          = bundleInfo.id;
        dto.registeringBundle = bundleInfo.symbolicName;
        // @formatter:off
        dto.properties        = refDTO.properties.entrySet()
                                                 .stream()
                                                 .collect(
                                                         toMap(Map.Entry::getKey, e -> arrayToString(e.getValue())));
        dto.usingBundles      = getUsingBundles(refDTO.usingBundles, context);
        dto.types             = getObjectClass(refDTO.properties);
        // @formatter:on

        return dto;
    }

    private List<String> getObjectClass(final Map<String, Object> properties) {
        final Object objectClass = properties.get(OBJECTCLASS);
        return Arrays.asList((String[]) objectClass);
    }

    static String arrayToString(final Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Object[]) {
            return Arrays.deepToString((Object[]) value);
        }
        if (value instanceof int[]) {
            return Arrays.toString((int[]) value);
        }
        if (value instanceof long[]) {
            return Arrays.toString((long[]) value);
        }
        if (value instanceof boolean[]) {
            return Arrays.toString((boolean[]) value);
        }
        if (value instanceof double[]) {
            return Arrays.toString((double[]) value);
        }
        if (value instanceof float[]) {
            return Arrays.toString((float[]) value);
        }
        if (value instanceof short[]) {
            return Arrays.toString((short[]) value);
        }
        if (value instanceof byte[]) {
            return Arrays.toString((byte[]) value);
        }
        if (value instanceof char[]) {
            return Arrays.toString((char[]) value);
        }
        return value.toString();
    }

    private List<XBundleInfoDTO> getUsingBundles(final long[] usingBundles, final BundleContext context) {
        if (usingBundles == null || usingBundles.length == 0) {
            return java.util.Collections.emptyList();
        }
        final List<XBundleInfoDTO> bundles = new ArrayList<>(usingBundles.length);
        for (final long id : usingBundles) {
            final String bsn = bsn(id, context);

            final XBundleInfoDTO dto = new XBundleInfoDTO();
            dto.id           = id;
            dto.symbolicName = bsn;

            bundles.add(dto);
        }
        return bundles;
    }

    private String bsn(final long id, final BundleContext context) {
        final Bundle bundle = context.getBundle(id);
        return bundle == null ? null : bundle.getSymbolicName();
    }

}
