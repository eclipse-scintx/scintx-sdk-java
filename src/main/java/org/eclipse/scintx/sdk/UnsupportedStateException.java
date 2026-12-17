// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

/** A saved submission has an unknown lifecycle state. */
public final class UnsupportedStateException extends GatewayException {
    UnsupportedStateException(Submission submission) {
        super("Unknown submission state: " + submission.statusText(), submission.id(), submission,
                null);
    }
}
