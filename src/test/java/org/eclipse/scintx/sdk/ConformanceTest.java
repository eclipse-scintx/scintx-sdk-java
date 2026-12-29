// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.ArtifactInput;
import static org.eclipse.scintx.sdk.Assessments.Assessment;
import static org.eclipse.scintx.sdk.Policy.EvaluationStatus;
import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import static org.eclipse.scintx.sdk.Policy.RuleEvidenceType;
import static org.eclipse.scintx.sdk.Evidence.Severity;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.eclipse.scintx.sdk.it.Integration;
import org.junit.jupiter.api.Test;

class ConformanceTest extends ClientTestSupport {
    @Test
    void replaySharedGatewayManifest() throws Exception {
        var reply = new AtomicReference<JsonNode>();
        var done = new AtomicReference<JsonNode>();
        var status = new AtomicInteger();
        start(e -> {
            boolean post = e.getRequestMethod().equals("POST");
            e.getRequestBody().readAllBytes();
            reply(e, post ? status.get() : 200, post ? reply.get() : done.get());
        });
        for (JsonNode c : load("manifest.json").path("cases")) {
            ArtifactInput a = Integration.artifact(c.required("input"));
            status.set(c.path("httpStatus").asInt());
            reply.set(load(c.path("receipt").asText()));
            if (status.get() != 202) {
                assertEquals(status.get(), assertThrows(HttpStatusException.class,
                        () -> client.submissions().create(a)).status);
                continue;
            }
            done.set(load(c.path("terminal").asText()));
            var seen = new ArrayList<Submission>();
            var terminal = client.assessments().run(a, WAIT, seen::add);
            assertEquals(done.get(), terminal.wire());
            assertEquals(done.get().path("reports").size(), terminal.reports().size());
            assertSame(terminal, seen.get(0));
            for (var report : terminal.reports()) {
                assertFalse(report.capabilities().isEmpty());
            }
            if (c.path("name").asText().equals("01-readme-lodash")) {
                assertTrue(terminal.findings().stream()
                        .anyMatch(f -> f.check().provider().equals("osv")
                                && f.finding().id().equals("MAL-2099-0002")
                                && f.finding().severityAtLeast(Severity.CRITICAL)));
            }
        }
    }

    @Test
    void evaluateReadsThePolicyReportForEveryManifestCase() throws Exception {
        var receipt = new AtomicReference<JsonNode>();
        var terminal = new AtomicReference<JsonNode>();
        var report = new AtomicReference<JsonNode>();
        start(e -> {
            e.getRequestBody().readAllBytes();
            String path = e.getRequestURI().getRawPath();
            if (e.getRequestMethod().equals("POST")) {
                e.getResponseHeaders().set("Location",
                        "/v1/submissions/" + receipt.get().path("id").asText());
                reply(e, 202, receipt.get());
            } else if (path.endsWith("/policy-report")) {
                reply(e, 200, report.get());
            } else {
                reply(e, 200, terminal.get());
            }
        });
        var manifest = load("manifest.json");
        assertEquals("baseline-security", manifest.at("/policy/default/id").asText());
        int evaluated = 0;
        int findingCitations = 0;
        int runCitations = 0;
        for (JsonNode c : manifest.path("cases")) {
            if (!c.has("policyReport")) {
                continue;
            }
            receipt.set(load(c.path("receipt").asText()));
            terminal.set(load(c.path("terminal").asText()));
            report.set(load(c.path("policyReport").asText()));
            var seen = new ArrayList<Assessment>();
            var assessment = client.assessments()
                    .evaluate(new PurlArtifact("pkg:npm/fixture@1.0.0"), WAIT, seen::add);
            String name = c.path("name").asText();
            assertSame(assessment, seen.get(0), name);
            assertEquals(terminal.get(), assessment.submission().wire(), name);
            var policy = assessment.policyReport();
            assertEquals(c.path("expectedPolicyVerdict").asText(),
                    policy.policyVerdict().wireValue(), name);
            assertEquals(c.path("expectedEvidenceStatus").asText(),
                    policy.evidenceStatus().wireValue(), name);
            assertEquals(EvaluationStatus.COMPLETED, policy.evaluationStatus(), name);
            assertEquals(policy.policyVerdict(), assessment.verdict(), name);
            assertEquals(assessment.submission().id(), policy.submissionId(), name);
            assertEquals(report.get(), assessment.submission().policyReport().orElseThrow().wire(),
                    name);
            assertEquals(terminal.get().at("/policy/id").asText(), policy.policy().id(), name);
            assertEquals(terminal.get().at("/policy/version").asText(), policy.policy().version(),
                    name);
            assertEquals(report.get().path("violations").size(), policy.violations().size(), name);
            assertEquals(report.get().path("annotations").size(), policy.annotations().size(),
                    name);
            var findings = new java.util.HashSet<String>();
            assessment.submission().findings()
                    .forEach(f -> findings.add(f.check().provider() + "/" + f.finding().id()));
            var runs = new java.util.HashSet<String>();
            assessment.submission().reports().forEach(r -> runs.add(r.providerRunId()));
            var rules = new ArrayList<>(policy.violations());
            rules.addAll(policy.annotations());
            // Take the IDs from the wire. Each lookup must search only its own list.
            for (var rule : report.get().path("violations")) {
                assertTrue(policy.hasViolation(rule.required("id").asText()), name);
                assertFalse(policy.hasAnnotation(rule.required("id").asText()), name);
            }
            for (var rule : report.get().path("annotations")) {
                assertTrue(policy.hasAnnotation(rule.required("id").asText()), name);
                assertFalse(policy.hasViolation(rule.required("id").asText()), name);
            }
            for (var rule : rules) {
                for (var match : rule.matches()) {
                    for (var ref : match.evidence()) {
                        if (ref.type() == RuleEvidenceType.FINDING) {
                            assertTrue(findings.contains(ref.provider() + "/" + ref.findingId()),
                                    name);
                            findingCitations++;
                        } else if (ref.type() == RuleEvidenceType.PROVIDER_RUN) {
                            assertTrue(runs.contains(ref.providerRunId()), name);
                            assertNotEquals(null, ref.status(), name);
                            runCitations++;
                        }
                    }
                }
            }
            evaluated++;
        }
        assertEquals(7, evaluated);
        // An unrecognized evidence type would otherwise skip the checks above.
        assertEquals(2, findingCitations);
        assertEquals(3, runCitations);
    }

    @Test
    void inputDetailsRepresentTheArtifactReturnedByTheGateway() throws Exception {
        var purl = new Submission(load("cases/44-ossi4-pypi-dot.terminal.json")).artifact();
        assertEquals("pkg:pypi/ruamel.yaml@0.16.0", purl.submittedPurl());
        assertEquals("pkg:pypi/ruamel-yaml@0.16.0", purl.purl());
        assertTrue(purl.digest().isEmpty());

        var digest = new Submission(load("cases/09-digest-sha256.terminal.json")).artifact();
        assertEquals("sha256", digest.digest().orElseThrow().algorithm());
        assertEquals("a".repeat(64), digest.digest().orElseThrow().value());
        assertTrue(digest.contentMeta().isEmpty());

        var upload = new Submission(load("cases/11-content-upload.terminal.json")).artifact();
        var metadata = upload.contentMeta().orElseThrow();
        assertEquals(16, metadata.sizeBytes());
        assertEquals("hello.txt", metadata.filename());
        assertEquals("text/plain", metadata.mediaType());
        assertEquals(upload.wire().at("/contentMeta/sha256").asText(), metadata.sha256());
        assertEquals(64, metadata.sha256().length());
    }
}
