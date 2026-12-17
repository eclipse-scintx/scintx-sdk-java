// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Errors.withContext;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;

/**
 * Synchronous M2 gateway client. Interrupt the calling thread to cancel a
 * request or wait.
 */
public final class ScintxClient implements AutoCloseable {
    /**
     * A fresh mapper. Its settings never affect other consumers or gateway
     * requests.
     */
    public static ObjectMapper jsonMapper() {
        return GatewayJson.consumerMapper();
    }

    private final HttpClient owned;

    private final GeneratedOperations api;
    private final Submissions submissions;
    private final Assessments assessments;

    public ScintxClient(Config config) {
        this(config, GatewayHttp.defaultClient(config), true);
    }

    /** The caller retains ownership of the supplied HTTP client. */
    public ScintxClient(Config config, HttpClient http) {
        this(config, http, false);
    }

    private ScintxClient(Config config, HttpClient http, boolean ownsClient) {
        owned = ownsClient ? http : null;
        api = new GeneratedOperations(new GatewayHttp(config, http));
        submissions = new Submissions(api);
        assessments = new Assessments(submissions);
    }

    public Submissions submissions() {
        return submissions;
    }

    public Assessments assessments() {
        return assessments;
    }

    @Override
    public void close() {
        // The Java 17 API has no close operation. Newer clients implement
        // AutoCloseable.
        if (AutoCloseable.class.isInstance(owned)) {
            try {
                AutoCloseable.class.cast(owned).close();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while closing HTTP client", ex);
            } catch (Exception ex) {
                throw new IllegalStateException("Could not close HTTP client", ex);
            }
        }
    }

    public JsonNode health() throws IOException, InterruptedException {
        return probe(api::health);
    }

    public JsonNode ready() throws IOException, InterruptedException {
        return probe(api::ready);
    }

    @FunctionalInterface
    private interface Probe {
        GeneratedOperations.Response<? extends WireModel> get(long end)
                throws IOException, InterruptedException;
    }

    private static JsonNode probe(Probe operation) throws IOException, InterruptedException {
        try {
            return operation.get(Long.MAX_VALUE).decode().raw;
        } catch (GatewayException ex) {
            throw ex;
        } catch (IOException ex) {
            throw withContext(ex, null, null, Long.MAX_VALUE);
        }
    }
}
