// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.JsonNode;

/** An HTTP error response, including the gateway problem and any retry hint. */
public final class HttpStatusException extends GatewayException {
    public final int status;
    public final JsonNode problem;
    public final String method;
    public final String path;
    public final String retryAfter;

    HttpStatusException(String method, String path, int status, String retryAfter,
            JsonNode problem) {
        super(method + " " + path + " returned HTTP " + status, null, null, null);
        this.method = method;
        this.path = path;
        this.status = status;
        this.retryAfter = retryAfter;
        this.problem = problem;
    }

    HttpStatusException(HttpStatusException error, String id, Submission last) {
        super(error.getMessage(), id, last, error);
        method = error.method;
        path = error.path;
        retryAfter = error.retryAfter;
        status = error.status;
        problem = error.problem;
    }
}
