// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.time.Duration;

/**
 * The submission is not terminal yet, so the gateway has no policy report for
 * it.
 */
public final class PolicyReportPendingException extends GatewayException {
    public final Duration retryAfter;

    PolicyReportPendingException(String id, Submission last, Duration retryAfter,
            HttpStatusException cause) {
        super("Policy report for " + id + " is pending; retry after " + retryAfter, id, last,
                cause);
        this.retryAfter = retryAfter;
    }
}
