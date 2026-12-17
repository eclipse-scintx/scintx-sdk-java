// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.DigestArtifact;
import static org.eclipse.scintx.sdk.Policy.EvidenceStatus;
import static org.eclipse.scintx.sdk.Policy.PolicyReport;
import static org.eclipse.scintx.sdk.Policy.PolicyVerdict;
import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import static org.eclipse.scintx.sdk.Evidence.Severity;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigInteger;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SubmissionTest extends ClientTestSupport {
    @Test
    void receiptIdFormat() throws Exception {
        var id = new AtomicReference<String>();
        start(e -> {
            e.getResponseHeaders().set("Location", "/v1/submissions/" + ID);
            reply(e, 202, snapshot("accepted").put("id", id.get()));
        });
        for (var invalid : List.of("submission-demo", ID + "0", ID.substring(1),
                "submission-" + "A".repeat(32), ID + "/other")) {
            id.set(invalid);
            var failure = assertThrows(AmbiguousSubmissionException.class,
                    () -> client.submissions().create(new PurlArtifact(PURL)));
            var error = assertInstanceOf(ProtocolException.class, failure.getCause());
            assertNull(error.submissionId);
            assertNull(error.submission);
        }
        id.set("submission-" + "abcdef01".repeat(4));
        assertEquals(id.get(), client.submissions().create(new PurlArtifact(PURL)).id());
        assertEquals("submission-demo", client.submissions().get("submission-demo").id());
        assertEquals(Collections.nCopies(6, "POST /proxy/v1/submissions"), calls);
    }

    @Test
    void submissionLocationConflict() throws Exception {
        var behavior = load("sdk-behavior.json");
        var conflict = behavior.required("submission-location-conflict").required("location")
                .asText();
        var terminal = load(behavior.required("terminal").asText());
        var id = terminal.required("id").asText();
        var path = "/v1/submissions/" + id;
        assertNotEquals(path, conflict);
        var locations = new AtomicReference<List<String>>();
        start(e -> {
            if (e.getRequestMethod().equals("POST")) {
                e.getRequestBody().readAllBytes();
                locations.get().forEach(value -> e.getResponseHeaders().add("Location", value));
                reply(e, 202, terminal);
            } else {
                reply(e, 200, terminal);
            }
        });
        var input = new PurlArtifact(behavior.required("artifact").required("purl").asText());
        for (var headers : List.of(List.of(conflict), List.of("https://gateway.example" + path),
                List.of("/proxy" + path), List.of("invalid"), List.of(conflict, path),
                List.<String>of())) {
            locations.set(headers);
            calls.clear();
            var job = client.submissions().create(input);
            assertEquals(id, job.id());
            assertEquals(terminal, job.acceptedSnapshot().wire());
            assertNull(client.submissions().get(id).acceptedSnapshot());
            assertThrows(NoSuchMethodException.class, () -> job.getClass().getMethod("snapshot"));
            assertEquals(terminal, job.fetch().wire());
            assertEquals(List.of("POST /proxy/v1/submissions", "GET /proxy" + path), calls);
        }
    }

    @Test
    void submissionOutcomes() throws Exception {
        var status = new AtomicInteger();
        var started = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        start(e -> {
            e.getRequestBody().readAllBytes();
            if (status.get() == 0) {
                started.countDown();
                release.await(5, java.util.concurrent.TimeUnit.SECONDS);
                return;
            }
            String title = status.get() == 500 ? "storage_error" : "gateway_error";
            reply(e, status.get(),
                    ScintxClient.jsonMapper().createObjectNode().put("title", title));
        });
        var input = new PurlArtifact(PURL);
        for (int code : List.of(500, 502, 504)) {
            status.set(code);
            var failure = assertThrows(AmbiguousSubmissionException.class,
                    () -> client.submissions().create(input));
            var cause = assertInstanceOf(HttpStatusException.class, failure.getCause());
            assertNull(cause.submissionId);
            assertEquals(code, cause.status);
        }
        status.set(422);
        assertEquals(422, assertThrows(HttpStatusException.class,
                () -> client.submissions().create(input)).status);
        status.set(0);
        var interrupted = new AtomicReference<Exception>();
        var sender = new Thread(() -> {
            try {
                client.submissions().create(input);
            } catch (IOException | InterruptedException ex) {
                interrupted.set(ex);
            }
        });
        sender.start();
        try {
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            sender.interrupt();
            sender.join(5000);
            assertTrue(interrupted.get() instanceof AmbiguousSubmissionException);
            assertTrue(interrupted.get().getCause() instanceof InterruptedException);
        } finally {
            release.countDown();
        }
        assertEquals(Collections.nCopies(5, "POST /proxy/v1/submissions"), calls);
        var disconnected = newClient();
        server.stop(0);
        server = null;
        var refused = assertThrows(TransportException.class,
                () -> disconnected.submissions().create(input));
        assertInstanceOf(ConnectException.class, refused.getCause());
        assertNull(refused.submissionId);
        assertNull(refused.submission);
    }

    @Test
    void submissionUncertainServerError() throws Exception {
        var bodies = List.of("", "upstream reset", "{\"title\":\"internal_error\"}",
                "{\"title\":\"storage_error\",\"detail\":\"" + "x".repeat(8192) + "\"}");
        start(e -> {
            e.getRequestBody().readAllBytes();
            var bytes = bodies.get(calls.size() - 1).getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(500, bytes.length);
            e.getResponseBody().write(bytes);
        });
        for (int i = 1; i <= bodies.size(); i++) {
            var error = assertThrows(AmbiguousSubmissionException.class,
                    () -> client.submissions().create(new PurlArtifact(PURL)));
            var cause = assertInstanceOf(HttpStatusException.class, error.getCause());
            assertEquals(500, cause.status);
            assertNull(cause.submissionId);
            assertEquals(Collections.nCopies(i, "POST /proxy/v1/submissions"), calls);
        }
    }

    @Test
    void submissionUnusableReceipt() throws Exception {
        var input = startUnusableReceipts();
        for (int attempt = 1; attempt <= 4; attempt++) {
            var error = assertThrows(AmbiguousSubmissionException.class,
                    () -> client.submissions().create(input));
            var cause = assertInstanceOf(ProtocolException.class, error.getCause());
            assertNull(cause.submissionId);
            assertNull(cause.submission);
            assertEquals(Collections.nCopies(attempt, "POST /proxy/v1/submissions"), calls);
        }
    }

    @Test
    void terminalContract() throws Exception {
        var completed = (ObjectNode) load("cases/02-clean-package.terminal.json");
        var partial = (ObjectNode) load("cases/50-oss-401-partial.terminal.json");
        var failed = (ObjectNode) load("cases/63-both-500-failed.terminal.json");
        for (var terminal : List.of(completed, partial, failed)) {
            assertTrue(Submission.parse(terminal).isTerminal());
            for (String key : List.of("reason", "completedAt")) {
                var missing = terminal.deepCopy();
                missing.remove(key);
                assertThrows(ProtocolException.class, () -> Submission.parse(missing));
            }
        }
        for (var invalid : List.of(completed.deepCopy().put("reason", "all_providers_failed"),
                partial.deepCopy().put("reason", "all_providers_completed"),
                failed.deepCopy().put("reason", "partial_provider_failure"),
                failed.deepCopy().put("error", ""), failed.deepCopy().without("error"),
                completed.deepCopy().put("error", "unexpected"),
                partial.deepCopy().put("reason", ""))) {
            assertThrows(ProtocolException.class, () -> Submission.parse(invalid));
        }
    }

    @Test
    void postOnceAmbiguousReceiptAndExplicitDuplicates() throws Exception {
        var mode = new AtomicInteger(0);
        start(e -> {
            e.getRequestBody().readAllBytes();
            switch (mode.get()) {
                case 0 -> e.close();
                case 1 -> {
                    e.getResponseHeaders().set("Location", "/v1/submissions/" + ID);
                    reply(e, 202, ScintxClient.jsonMapper().createObjectNode());
                }
                case 2 -> {
                    e.getResponseHeaders().set("Retry-After", "1");
                    reply(e, 429, ScintxClient.jsonMapper().createObjectNode().put("title",
                            "rate limited"));
                }
                default -> reply(e, 202, snapshot("accepted").put("id",
                        "submission-" + UUID.randomUUID().toString().replace("-", "")));
            }
        });
        var art = new PurlArtifact(PURL);
        assertThrows(AmbiguousSubmissionException.class, () -> client.submissions().create(art));
        mode.set(1);
        var invalid = assertThrows(AmbiguousSubmissionException.class,
                () -> client.submissions().create(art));
        assertNull(assertInstanceOf(ProtocolException.class, invalid.getCause()).submissionId);
        mode.set(2);
        assertEquals(429, assertThrows(HttpStatusException.class,
                () -> client.submissions().create(art)).status);
        mode.set(3);
        assertNotEquals(client.submissions().create(art).id(),
                client.submissions().create(art).id());
        assertEquals(Collections.nCopies(5, "POST /proxy/v1/submissions"), calls);
    }

    @Test
    void submissionDotSegments() throws Exception {
        start(e -> reply(e, 202, snapshot("accepted").put("id", "..")));
        for (String id : List.of(".", "..")) {
            assertThrows(IllegalArgumentException.class, () -> client.submissions().get(id));
            assertThrows(ProtocolException.class,
                    () -> Submission.parse(snapshot("accepted").put("id", id)));
        }
        assertTrue(calls.isEmpty());
        var invalid = assertThrows(AmbiguousSubmissionException.class,
                () -> client.submissions().create(new PurlArtifact(PURL)));
        assertNull(assertInstanceOf(ProtocolException.class, invalid.getCause()).submissionId);
        assertEquals(List.of("POST /proxy/v1/submissions"), calls);
    }

    @Test
    void submissionDetails() throws Exception {
        var data = (ObjectNode) load("cases/02-clean-package.terminal.json");
        var submission = Submission.parse(data);
        assertEquals("all_providers_completed", submission.reason());
        assertEquals("baseline-security", submission.policy().orElseThrow().id());
        assertEquals("1.0.0", submission.policy().orElseThrow().version());
        assertEquals(java.math.BigInteger.TWO,
                submission.providerSummary().orElseThrow().completed());
        assertEquals(PolicyVerdict.SATISFIED, submission.policyVerdict().orElseThrow());
        assertEquals(EvidenceStatus.COMPLETE, submission.evidenceStatus().orElseThrow());
        data.remove("policyReport");
        data.put("reason", "future").put("policyVerdict", "new").put("evidenceStatus", "changed");
        var future = Submission.parse(data);
        assertEquals(PolicyVerdict.UNKNOWN, future.policyVerdict().orElseThrow());
        assertEquals(EvidenceStatus.UNKNOWN, future.evidenceStatus().orElseThrow());
        assertEquals("future", future.reason());
        assertEquals("new", future.wire().required("policyVerdict").asText());
        var accepted = Submission.parse(snapshot("accepted"));
        assertNull(accepted.reason());
        assertTrue(accepted.providerSummary().isEmpty() && accepted.policyVerdict().isEmpty()
                && accepted.evidenceStatus().isEmpty() && accepted.policy().isEmpty());
    }

    @Test
    void exactIntegerAccessors() throws Exception {
        var snapshot = snapshot("running").put("attempts", Integer.MAX_VALUE).put("interruptions",
                Integer.MAX_VALUE);
        var limits = Submission.parse(snapshot);
        assertEquals(Integer.MAX_VALUE, limits.attempts());
        assertEquals(Integer.MAX_VALUE, limits.interruptions());
        long overflow = 1L + Integer.MAX_VALUE;
        var large = Submission.parse(
                snapshot.deepCopy().put("attempts", overflow).put("interruptions", overflow));
        assertThrows(ArithmeticException.class, large::attempts);
        assertThrows(ArithmeticException.class, large::interruptions);
        assertEquals(overflow, large.wire().required("attempts").longValue());

        var file = load("cases/11-content-upload.terminal.json");
        var metadata = (ObjectNode) file.at("/artifact/contentMeta");
        metadata.put("sizeBytes", Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE,
                Submission.parse(file).artifact().contentMeta().orElseThrow().sizeBytes());
        var oversized = BigInteger.ONE.shiftLeft(63);
        metadata.put("sizeBytes", oversized);
        var artifact = Submission.parse(file).artifact();
        assertThrows(ArithmeticException.class, artifact::contentMeta);
        assertEquals(oversized, artifact.wire().at("/contentMeta/sizeBytes").bigIntegerValue());
    }

    @Test
    void parityHelpersRestoreSavedDocumentsAndParseDigests() throws Exception {
        var digest = DigestArtifact.fromHex("SHA256:" + "AB".repeat(32));
        assertEquals(new DigestArtifact("sha256", "ab".repeat(32)), digest);
        assertEquals("sha512", DigestArtifact.fromHex("c".repeat(128)).digest().algorithm());
        assertThrows(IllegalArgumentException.class,
                () -> DigestArtifact.fromHex("sha512:" + "a".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> DigestArtifact.fromHex("abc"));
        var future = snapshot("running");
        future.putObject("artifact").putObject("digest").put("algorithm", "future").put("value",
                "Fa");
        var observed = Submission.parse(future).artifact().digest().orElseThrow();
        assertEquals(new Artifact.Digest("future", "Fa"), observed);
        assertThrows(IllegalArgumentException.class, () -> new DigestArtifact(observed));

        var saved = load("cases/01-readme-lodash.terminal.json");
        var restored = Submission.parse(saved);
        assertEquals(saved.path("id").asText(), restored.id());
        assertTrue(restored.hasFindingAtLeast(Severity.CRITICAL));
        var broken = saved.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) broken).put("schemaVersion", "2");
        assertThrows(ProtocolException.class, () -> Submission.parse(broken));

        var report = PolicyReport.parse(load("cases/01-readme-lodash.policy-report.json"),
                restored.id());
        assertEquals("1", report.schemaVersion());
        assertEquals(restored.artifact(), report.artifact());
        assertTrue(report.hasViolation("known-malware"));
        assertFalse(report.hasViolation("x"));
        assertTrue(report.hasAnnotation("needs-review"));
        assertFalse(report.hasAnnotation("x"));
        assertTrue(report.id() != null && report.aggregateReportId() != null);
        var match = report.violations().get(0).matches().get(0);
        assertEquals(saved.path("artifact"), match.artifact().wire());
        assertTrue(match.dependencyPath().isEmpty());
        assertTrue(report.violations().get(0).description() != null);
        assertThrows(ProtocolException.class, () -> PolicyReport
                .parse(load("cases/01-readme-lodash.policy-report.json"), "submission-other"));
    }

    @Test
    void parserOwnership() throws Exception {
        var saved = (ObjectNode) load("cases/02-clean-package.terminal.json");
        var id = saved.required("id").asText();
        var aggregate = (ObjectNode) saved.required("aggregateReport");
        var policy = (ObjectNode) saved.required("policyReport");
        for (var node : List.of(saved, aggregate, policy)) {
            node.putObject("extension").put("value", 42);
        }
        var expected = saved.deepCopy();
        var submission = Submission.parse(saved);
        var report = Reports.AggregateReport.parse(aggregate, id);
        var decision = PolicyReport.parse(policy, id);
        for (var node : List.of(saved, aggregate, policy)) {
            ((ObjectNode) node.required("artifact")).put("purl", "edited");
            ((ObjectNode) node.required("extension")).put("value", 99);
            node.put("id", "edited");
        }
        policy.put("policyVerdict", "violated");
        assertEquals(expected, submission.wire());
        assertEquals(expected.required("aggregateReport"), report.wire());
        assertEquals(expected.required("policyReport"), decision.wire());
        assertEquals(submission.artifact(), report.artifact());
        assertEquals(submission.artifact(), decision.artifact());
        assertEquals(PolicyVerdict.SATISFIED, decision.policyVerdict());

        // Caller edits to the returned observation must not leave stale typed fields.
        ((ObjectNode) decision.wire()).put("policyVerdict", "violated");
        assertEquals(decision.wire().required("policyVerdict").asText(),
                decision.policyVerdict().wireValue());
        assertEquals(PolicyVerdict.SATISFIED,
                submission.policyReport().orElseThrow().policyVerdict());
        assertEquals(0, Reports.AggregateReport.class.getConstructors().length);
        assertEquals(0, PolicyReport.class.getConstructors().length);

        // Jackson's binary and POJO nodes can retain caller-owned references.
        var extension = (ObjectNode) load("cases/02-clean-package.terminal.json");
        extension.put("extra", new byte[]{1});
        assertThrows(ProtocolException.class, () -> Submission.parse(extension));
        extension.putPOJO("extra", new StringBuilder("mutable"));
        assertThrows(ProtocolException.class, () -> Submission.parse(extension));
    }
}
