// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

/** The workflow deadline expired before completion was observed. */
public final class PollTimeoutException extends GatewayException {
    PollTimeoutException(String id, Submission sub) {
        this(id, sub, null);
    }

    PollTimeoutException(String id, Submission sub, Throwable cause) {
        super("Submission wait deadline exceeded", id, sub, cause);
    }
}
