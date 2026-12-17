// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.IOException;

/** A network or transfer failure. The underlying I/O error is the cause. */
public final class TransportException extends GatewayException {
    TransportException(String id, Submission last, IOException cause) {
        super("Gateway transport failed", id, last, cause);
    }
}
