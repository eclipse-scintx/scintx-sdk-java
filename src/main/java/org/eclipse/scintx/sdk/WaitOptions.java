// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.time.Duration;

/** Polling interval and total workflow deadline. */
public record WaitOptions(Duration deadline, Duration poll) {
    public WaitOptions {
        if (deadline == null || poll == null || deadline.isNegative() || deadline.isZero()
                || poll.isNegative() || poll.isZero()) {
            throw new IllegalArgumentException("Positive polling bounds required");
        }
    }

    public static WaitOptions defaults() {
        return new WaitOptions(Duration.ofMillis(Constants.DEFAULT_DEADLINE_MS),
                Duration.ofMillis(Constants.DEFAULT_POLL_INTERVAL_MS));
    }
}
