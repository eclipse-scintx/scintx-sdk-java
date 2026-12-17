// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk.it;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.eclipse.scintx.sdk.Artifact.ArtifactInput;
import org.eclipse.scintx.sdk.Artifact.ContentArtifact;
import org.eclipse.scintx.sdk.Artifact.DigestArtifact;
import org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import org.eclipse.scintx.sdk.Config;
import org.eclipse.scintx.sdk.HttpStatusException;
import org.eclipse.scintx.sdk.ScintxClient;
import org.eclipse.scintx.sdk.Submission;
import org.eclipse.scintx.sdk.WaitOptions;

/**
 * Exercise the packaged client against the gateway with recorded provider
 * responses.
 */
public final class Integration {
    private static final Path FIXTURES = Path.of("tests/fixtures/m2");
    private static final WaitOptions WAIT = new WaitOptions(Duration.ofSeconds(60),
            Duration.ofMillis(100));

    private static JsonNode fixture(String name) throws Exception {
        return ScintxClient.jsonMapper().readTree(FIXTURES.resolve(name).toFile());
    }

    private static JsonNode counts(HttpClient http, String mock) throws Exception {
        if (mock == null || mock.isBlank()) {
            return null;
        }
        var request = HttpRequest.newBuilder(URI.create(mock + "/counts"))
                .timeout(Duration.ofSeconds(10)).GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new AssertionError("Fixture counts returned HTTP " + response.statusCode());
        }
        return ScintxClient.jsonMapper().readTree(response.body());
    }

    private static void checkCalls(String name, JsonNode expected, JsonNode before,
            JsonNode after) {
        for (String provider : List.of("osv", "ossindex")) {
            int delta = after.required(provider).asInt() - before.required(provider).asInt();
            if (delta != expected.required(provider).asInt()) {
                throw new AssertionError(name + ": unexpected " + provider + " count " + delta);
            }
        }
        if (!after.required("unmatched").equals(before.required("unmatched"))) {
            throw new AssertionError(name + ": unmatched provider request");
        }
    }

    public static ArtifactInput artifact(JsonNode input) {
        var artifact = input.path("artifact");
        if (artifact.has("purl")) {
            return new PurlArtifact(artifact.required("purl").asText());
        }
        if (artifact.has("digest")) {
            var digest = artifact.required("digest");
            return new DigestArtifact(digest.required("algorithm").asText(),
                    digest.required("value").asText());
        }
        return ContentArtifact.of(
                Base64.getDecoder().decode(input.required("contentBase64").asText()),
                input.required("filename").asText(), input.required("mediaType").asText());
    }

    private static String checkCase(ScintxClient client, JsonNode scenario) throws Exception {
        var input = artifact(scenario.required("input"));
        String name = scenario.required("name").asText();
        int status = scenario.required("httpStatus").asInt();
        if (status != 202) {
            try {
                client.submissions().create(input);
            } catch (HttpStatusException ex) {
                if (ex.status != status) {
                    throw ex;
                }
                return null;
            }
            throw new AssertionError(name + ": expected HTTP " + status);
        }

        var job = client.submissions().create(input);
        if (!job.id().equals(job.acceptedSnapshot().id())) {
            throw new AssertionError(name + ": unexpected receipt ID");
        }
        var seen = new ArrayList<Submission>();
        var snapshot = client.submissions().get(job.id()).waitForCompletion(WAIT, seen::add);
        if (seen.size() != 1 || seen.get(0) != snapshot || !snapshot.id().equals(job.id())
                || !client.submissions().get(job.id()).fetch().equals(snapshot)) {
            throw new AssertionError(name + ": inconsistent callback or saved-ID lookup");
        }
        var expected = fixture(scenario.required("terminal").asText());
        var actual = snapshot.wire();
        if (!scenario.required("status").equals(actual.required("status"))
                || !expected.required("status").equals(actual.required("status"))
                || !expected.required("artifact").equals(actual.required("artifact"))) {
            throw new AssertionError(name + ": unexpected terminal submission");
        }
        var reports = snapshot.reports();
        if (reports.size() != expected.required("reports").size()) {
            throw new AssertionError(name + ": unexpected provider count");
        }
        for (var reference : expected.required("reports")) {
            String provider = reference.required("provider").asText();
            var report = reports.stream().filter(r -> provider.equals(r.provider())).findFirst()
                    .orElseThrow();
            if (!report.providerRunId().contains(job.id())
                    || !reference.required("adapterVersion").asText()
                            .equals(report.adapterVersion())
                    || !reference.required("providerVerdict")
                            .equals(report.wire().required("providerVerdict"))
                    || !reference.required("capabilities")
                            .equals(report.wire().required("capabilities"))) {
                throw new AssertionError(name + ": unexpected evidence from " + provider);
            }
        }
        var aggregate = job.fetchAggregateReport();
        if (!aggregate.equals(snapshot.aggregateReport().orElseThrow())
                || !job.id().equals(aggregate.submissionId())) {
            throw new AssertionError(name + ": inconsistent aggregate report");
        }
        var decision = job.fetchPolicyReport();
        var policy = decision.wire();
        if (!policy.equals(snapshot.policyReport().orElseThrow().wire())
                || !job.id().equals(decision.submissionId())
                || !aggregate.id().equals(decision.aggregateReportId())
                || !policy.required("policyVerdict")
                        .equals(scenario.required("expectedPolicyVerdict"))
                || !policy.required("evidenceStatus")
                        .equals(scenario.required("expectedEvidenceStatus"))
                || !policy.required("policyVerdict").equals(actual.required("policyVerdict"))
                || !policy.required("evidenceStatus").equals(actual.required("evidenceStatus"))) {
            throw new AssertionError(name + ": inconsistent policy report");
        }
        var observation = ScintxClient.jsonMapper().createObjectNode().put("case", name)
                .put("id", snapshot.id()).put("status", snapshot.statusText())
                .put("policyVerdict", decision.policyVerdict().wireValue())
                .put("evidenceStatus", decision.evidenceStatus().wireValue())
                .put("aggregateReportId", aggregate.id())
                .put("providerReportCount", aggregate.providerReports().size());
        System.out.println("observation " + observation);
        return job.id();
    }

    public static void main(String[] args) throws Exception {
        var config = Config.builder(System.getenv("SCINTX_BASE_URL"))
                .token(System.getenv("SCINTX_TOKEN")).allowInsecureHttp(
                        Boolean.parseBoolean(System.getenv("SCINTX_ALLOW_INSECURE_HTTP")))
                .build();
        try (var client = new ScintxClient(config)) {
            if (args.length > 0) {
                var job = client.submissions().create(new PurlArtifact(args[0]));
                System.out.println(job.waitForCompletion(WAIT).wire());
                return;
            }
            if (!"ok".equals(client.health().required("status").asText())
                    || !"ready".equals(client.ready().required("status").asText())) {
                throw new AssertionError("Gateway is not ready");
            }
            var manifest = fixture("manifest.json");
            var mock = System.getenv("SCINTX_REFERENCE_MOCK_URL");
            var http = HttpClient.newHttpClient();
            ArtifactInput clean = null;
            for (var scenario : manifest.required("cases")) {
                String name = scenario.required("name").asText();
                var before = counts(http, mock);
                String id = checkCase(client, scenario);
                if (before != null) {
                    checkCalls(name, scenario.required("providerCalls"), before,
                            counts(http, mock));
                }
                System.out.println(name + " " + scenario.required("httpStatus").asInt() + " "
                        + (id == null
                                ? "rejected"
                                : scenario.required("status").asText() + " " + id));
                if ("02-clean-package".equals(name)) {
                    clean = artifact(scenario.required("input"));
                }
            }
            if (clean == null) {
                throw new AssertionError("Missing 02-clean-package input");
            }
            var first = client.submissions().create(clean);
            var second = client.submissions().create(clean);
            if (first.id().equals(second.id())) {
                throw new AssertionError("Explicit duplicate submissions must have distinct IDs");
            }
            for (var job : List.of(first, second)) {
                if (!"completed".equals(job.waitForCompletion(WAIT).statusText())) {
                    throw new AssertionError("Duplicate submission did not complete");
                }
            }
            System.out.println("duplicate-create completed");
        }
    }
}
