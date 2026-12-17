// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Errors.withContext;
import static org.eclipse.scintx.sdk.GatewayHttp.checkInterrupted;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.eclipse.scintx.sdk.Submission.SubmissionStatus;
import org.eclipse.scintx.sdk.Submissions.SubmissionHandle;

/**
 * Poll until the first terminal snapshot within the caller's remaining
 * deadline.
 */
final class Polling {
    private Polling() {
    }

    static Submission waitUntil(SubmissionHandle handle, WaitOptions options, long end,
            Consumer<Submission> onComplete) throws IOException, InterruptedException {
        String id = handle.id();
        Submission sub = handle.receiptCopy();
        long delay = options.poll()
                .compareTo(Duration.ofMillis(Constants.MAX_POLL_INTERVAL_MS)) >= 0
                        ? Constants.MAX_POLL_INTERVAL_MS
                        : Math.max(1, options.poll().toMillis());
        try {
            while (true) {
                checkInterrupted();
                if (System.nanoTime() >= end) {
                    throw new PollTimeoutException(id, sub);
                }
                if (sub != null) {
                    if (isComplete(id, sub)) {
                        break;
                    }
                    TimeUnit.NANOSECONDS.sleep(Math.min(TimeUnit.MILLISECONDS.toNanos(delay),
                            Math.max(0, end - System.nanoTime())));
                    if (System.nanoTime() >= end) {
                        throw new PollTimeoutException(id, sub);
                    }
                    delay = nextDelayMillis(delay);
                }
                try {
                    sub = handle.read(end);
                } catch (IOException ex) {
                    throw withContext(ex, id, sub, end);
                }
            }
        } catch (InterruptedException ex) {
            throw new PollInterruptedException(id, sub, ex);
        }
        if (onComplete != null) {
            onComplete.accept(sub);
        }
        return sub;
    }

    static long nextDelayMillis(long current) {
        // Integer truncation alone would leave 1 ms and 2 ms unchanged forever.
        return Math.min(Constants.MAX_POLL_INTERVAL_MS,
                Math.max(current + 1, (long) (current * Constants.POLL_MULTIPLIER)));
    }

    private static boolean isComplete(String id, Submission sub)
            throws ProtocolException, UnsupportedStateException {
        if (!id.equals(sub.id())) {
            throw new ProtocolException("Submission ID does not match the request");
        }
        if (sub.isTerminal()) {
            return true;
        }
        if (sub.status() != SubmissionStatus.ACCEPTED && sub.status() != SubmissionStatus.RUNNING) {
            throw new UnsupportedStateException(sub);
        }
        return false;
    }
}
