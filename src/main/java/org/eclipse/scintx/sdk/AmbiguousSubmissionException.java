// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

/** The gateway may have accepted the job. Do not retry automatically. */
public final class AmbiguousSubmissionException extends GatewayException {
    AmbiguousSubmissionException(Throwable cause) {
        super("Submission may have been accepted; the SDK did not repeat the POST", null, null,
                cause);
    }
}
