// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

/** Local cancellation after a submission ID is known. */
public final class PollInterruptedException extends InterruptedException {
    public final String submissionId;
    public final Submission submission;

    PollInterruptedException(String id, Submission last, InterruptedException cause) {
        super("Submission monitoring interrupted");
        submissionId = id;
        submission = last;
        initCause(cause);
    }
}
