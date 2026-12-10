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
package com.osgifx.console.agent.redirector;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import com.osgifx.console.agent.provider.AgentServer;

/**
 * Handles the redirection of the output. Any text written to this PrintStream
 * is send to the supervisor. We are a bit careful here that we're breaking
 * recursive calls that can happen when there is shit happening deep down below.
 */
public final class RedirectOutput extends PrintStream {

    private static final Pattern              PROMPT_PATTERN = Pattern.compile("^>.*$");
    private static Timer                      timer;
    private static final Object               TIMER_LOCK = new Object();
    private final List<AgentServer>           agents;
    private final PrintStream                 out;
    private StringBuilder                       sb         = new StringBuilder();
    private final boolean                       err;
    private static final ThreadLocal<boolean[]> ON_STACK   = ThreadLocal.withInitial(() -> new boolean[1]);
    private TimerTask                           active;
    private String                            lastOutput = "";
    private final ReentrantLock               lock       = new ReentrantLock();

    /**
     * If we do not have an original, we create a null stream because the
     * PrintStream requires this.
     */
    private static class NullOutputStream extends OutputStream {
        @Override
        public void write(final int off) throws IOException {
        }

        @Override
        public void write(final byte[] b, final int off, final int len) throws IOException {
        }
    }

    public RedirectOutput(final List<AgentServer> agents, PrintStream out, final boolean err) {
        super(out == null ? out = newNullOutputStream() : out);
        this.agents = agents;
        this.out    = out;
        this.err    = err;
    }

    private static PrintStream newNullOutputStream() {
        return new PrintStream(new NullOutputStream());
    }

    @Override
    public void write(final int b) {
        this.write(new byte[] { (byte) b }, 0, 1);
    }

    @Override
    public void write(final byte[] b) {
        write(b, 0, b.length);
    }

    @Override
    public void write(final byte[] b, final int off, final int len) {
        if ((off | len | b.length - (len + off) | off + len) < 0) {
            throw new IndexOutOfBoundsException();
        }
        out.write(b, off, len);
        final boolean[] inWrite = ON_STACK.get();
        if (!inWrite[0]) {
            inWrite[0] = true;
            try {
                sb.append(new String(b, off, len, UTF_8)); // explicit UTF-8 encoding
                flushConditional();
            } catch (final Exception e) {
                // ignore stream buffering failure to avoid recursive logging
            } finally {
                inWrite[0] = false;
            }
        } else {
            out.println("[recursive output] " + new String(b, off, len, UTF_8));
        }
    }

    private static Timer getOrCreateTimer() {
        synchronized (TIMER_LOCK) {
            if (timer == null) {
                timer = new Timer("osgifx-redirect-output", true);
            }
            return timer;
        }
    }

    public static void shutdownTimer() {
        synchronized (TIMER_LOCK) {
            if (timer != null) {
                timer.cancel();
                timer.purge();
                timer = null;
            }
        }
    }

    private void flushConditional() {
        lock.lock();
        try {
            if (active != null) {
                return;
            }
            active = new TimerTask() {
                @Override
                public void run() {
                    lock.lock();
                    try {
                        active = null;
                    } finally {
                        lock.unlock();
                    }
                    flush();
                }
            };
            getOrCreateTimer().schedule(active, 300);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void flush() {
        final String output;
        lock.lock();
        try {
            if (sb.length() == 0) {
                return;
            }
            output = sb.toString();
            sb     = new StringBuilder();
        } finally {
            lock.unlock();
        }
        setLastOutput(output);
        for (final AgentServer agent : agents) {
            if (agent.quit) {
                continue;
            }
            try {
                if (err) {
                    agent.getSupervisor().stderr(output);
                } else {
                    agent.getSupervisor().stdout(output);
                }
            } catch (final InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            } catch (final Exception ie) {
                try {
                    agent.close();
                } catch (final IOException e) {
                }
            }
        }
        super.flush();
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (active != null) {
                active.cancel();
                active = null;
            }
        } finally {
            lock.unlock();
        }
        flush();
        super.close();
    }

    public PrintStream getOut() {
        return out;
    }

    public String getLastOutput() {
        return lastOutput;
    }

    private void setLastOutput(String out) {
        if (out != null && !out.isEmpty()) {
            out = PROMPT_PATTERN.matcher(out).replaceAll("");
            if (!out.isEmpty() && !out.startsWith("true")) {
                lastOutput = out;
            }
        }
    }
}
