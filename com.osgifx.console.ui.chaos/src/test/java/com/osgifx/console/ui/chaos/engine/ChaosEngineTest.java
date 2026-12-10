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
package com.osgifx.console.ui.chaos.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.osgifx.console.agent.Agent;
import com.osgifx.console.agent.dto.XBundleDTO;
import com.osgifx.console.data.provider.DataProvider;
import com.osgifx.console.executor.Executor;
import com.osgifx.console.supervisor.Supervisor;
import com.osgifx.console.ui.chaos.model.ActionLog;

import javafx.collections.FXCollections;

public class ChaosEngineTest {

    @Test
    public void testStartCycleAndStopCancelsTaskBeforeRevertingAllVictims() throws Exception {
        final var supervisor   = mock(Supervisor.class);
        final var agent        = mock(Agent.class);
        final var dataProvider = mock(DataProvider.class);
        final var executor     = mock(Executor.class);
        final var future       = mock(ScheduledFuture.class);

        when(supervisor.getAgent()).thenReturn(agent);

        final var targetBundle = new XBundleDTO();
        targetBundle.id           = 42L;
        targetBundle.symbolicName = "com.acme.payment.engine";
        when(dataProvider.bundles()).thenReturn(FXCollections.observableArrayList(targetBundle));

        final var capturedCycle = new AtomicReference<Runnable>();
        when(executor.scheduleAtFixedRate(any(Runnable.class), any(Duration.class), any(Duration.class)))
                .thenAnswer(inv -> {
                    capturedCycle.set(inv.getArgument(0));
                    return future;
                });

        final List<ActionLog> logs   = new CopyOnWriteArrayList<>();
        final var             engine = new ChaosEngine();
        final var             config = new ChaosConfig();
        config.targetType       = ChaosConfig.TargetType.BUNDLES;
        config.actionInterval   = 5;
        config.downtimeDuration = 60;
        config.concurrency      = 1;
        config.autoStopMinutes  = 10;

        engine.start(config, supervisor, dataProvider, executor, logs::add);
        assertTrue(engine.isRunning());
        assertNotNull(capturedCycle.get());

        // Execute one chaos cycle — should disrupt bundle 42
        capturedCycle.get().run();
        verify(agent).stop(42L);
        assertEquals(1, engine.getOfflineTargets().size());
        assertTrue(engine.getOfflineTargets().containsKey("com.acme.payment.engine"));

        // Halt Chaos — must cancel scheduledTask, revert bundle 42, and ignore any late cycle invocation
        engine.stop();
        assertFalse(engine.isRunning());
        verify(future).cancel(false);
        verify(agent).start(42L);
        assertTrue(engine.getOfflineTargets().isEmpty());

        // Late cycle run after stop() must be a no-op
        capturedCycle.get().run();
        assertTrue(engine.getOfflineTargets().isEmpty());
    }
}
