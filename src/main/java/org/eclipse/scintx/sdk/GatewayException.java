// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.IOException;

/**
 * Gateway failures, including ambiguous submissions and expired polling
 * deadlines. Request timeouts and thread interruptions retain their native
 * hierarchies. The ID and snapshot are absent when no submission can be
 * identified.
 */
public abstract class GatewayException extends IOException {
    public final String submissionId;
    public final Submission submission;

    GatewayException(String message, String id, Submission last, Throwable cause) {
        super(message, cause);
        submissionId = id;
        submission = last;
    }
}
