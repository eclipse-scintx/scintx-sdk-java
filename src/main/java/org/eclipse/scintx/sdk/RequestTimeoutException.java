// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.net.http.HttpTimeoutException;

/** A gateway request expired. */
public final class RequestTimeoutException extends HttpTimeoutException {
    public final String submissionId;
    public final Submission submission;

    RequestTimeoutException(String id, Submission last, HttpTimeoutException cause) {
        super("Gateway request timed out");
        submissionId = id;
        submission = last;
        initCause(cause);
    }
}
