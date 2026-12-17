// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpTimeoutException;

/** Attach recovery information to a failed observation. */
final class Errors {
    private Errors() {
    }

    static IOException transferFailure(Throwable cause) {
        // The JDK stream publisher can wrap the original read failure.
        if (cause instanceof UncheckedIOException wrapped
                && wrapped.getCause() instanceof UploadSource.UploadSourceException read) {
            return read;
        }
        if (cause instanceof IOException io) {
            return io;
        }
        if (cause instanceof RuntimeException runtime && !(cause instanceof UncheckedIOException)) {
            throw runtime;
        }
        return new IOException("Gateway transport failed", cause);
    }

    static IOException withContext(IOException error, String id, Submission last, long end) {
        if (error instanceof RequestTimeoutException request
                && request.getCause() instanceof HttpTimeoutException cause) {
            return new RequestTimeoutException(id, last, cause);
        }
        if (System.nanoTime() >= end) {
            return new PollTimeoutException(id, last, error);
        }
        if (error instanceof HttpStatusException response) {
            return new HttpStatusException(response, id, last);
        }
        if (error instanceof HttpTimeoutException timeout) {
            return new RequestTimeoutException(id, last, timeout);
        }
        if (error instanceof ProtocolException) {
            return new ProtocolException(error.getMessage(), id, last, error);
        }
        return new TransportException(id, last, error);
    }
}
