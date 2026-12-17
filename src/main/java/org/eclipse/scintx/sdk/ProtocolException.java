// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

/** The response does not satisfy the gateway protocol. */
public final class ProtocolException extends GatewayException {
    ProtocolException(String message) {
        this(message, null, null, null);
    }

    ProtocolException(String message, String id, Submission last, Throwable cause) {
        super(message, id, last, cause);
    }
}
