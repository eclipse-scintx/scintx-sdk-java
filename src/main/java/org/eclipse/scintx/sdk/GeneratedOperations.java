// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
// Generated from the SCINTX gateway OpenAPI document. Do not edit.
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URLEncoder;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.eclipse.scintx.sdk.WireModel.Decoder;

final class GeneratedOperations {
    @FunctionalInterface
    interface Transport {
        HttpResponse<byte[]> send(String method, String path, BodyPublisher body, String mediaType,
                long end) throws IOException, InterruptedException;
    }

    // Check the operation's expected success status before decoding its body.
    record Response<T>(HttpResponse<byte[]> raw, int status, Decoder<T> decoder) {
        JsonNode object() throws ProtocolException {
            return GatewayJson.parse(raw, status);
        }

        T decode() throws ProtocolException {
            return decoder.read(object());
        }
    }

    private final Transport transport;

    GeneratedOperations(Transport transport) {
        this.transport = transport;
    }

    private static String expand(String path, String key, String value) {
        var encoded = URLEncoder.encode(value, StandardCharsets.UTF_8);
        return path.replace("{" + key + "}", encoded.replace("+", "%20").replace(".", "%2E"));
    }

    Response<GeneratedModels.Submission> createSubmission(BodyPublisher body, String type, long end)
            throws IOException, InterruptedException {
        var path = "/v1/submissions";
        var response = transport.send("POST", path, body, type, end);
        return new Response<>(response, 202, GeneratedModels.Submission::new);
    }

    static String getAggregateReportPath(String id) {
        var path = "/v1/submissions/{id}/aggregate-report";
        path = expand(path, "id", id);
        return path;
    }

    Response<GeneratedModels.AggregateReport> getAggregateReport(String id, long end)
            throws IOException, InterruptedException {
        var path = getAggregateReportPath(id);
        var response = transport.send("GET", path, null, "", end);
        return new Response<>(response, 200, GeneratedModels.AggregateReport::new);
    }

    static String getPolicyReportPath(String id) {
        var path = "/v1/submissions/{id}/policy-report";
        path = expand(path, "id", id);
        return path;
    }

    Response<GeneratedModels.PolicyReport> getPolicyReport(String id, long end)
            throws IOException, InterruptedException {
        var path = getPolicyReportPath(id);
        var response = transport.send("GET", path, null, "", end);
        return new Response<>(response, 200, GeneratedModels.PolicyReport::new);
    }

    static String getSubmissionPath(String id) {
        var path = "/v1/submissions/{id}";
        path = expand(path, "id", id);
        return path;
    }

    Response<GeneratedModels.Submission> getSubmission(String id, long end)
            throws IOException, InterruptedException {
        var path = getSubmissionPath(id);
        var response = transport.send("GET", path, null, "", end);
        return new Response<>(response, 200, GeneratedModels.Submission::new);
    }

    Response<GeneratedModels.HealthResponse> health(long end)
            throws IOException, InterruptedException {
        var path = "/healthz";
        var response = transport.send("GET", path, null, "", end);
        return new Response<>(response, 200, GeneratedModels.HealthResponse::new);
    }

    Response<GeneratedModels.ReadyResponse> ready(long end)
            throws IOException, InterruptedException {
        var path = "/readyz";
        var response = transport.send("GET", path, null, "", end);
        return new Response<>(response, 200, GeneratedModels.ReadyResponse::new);
    }
}
