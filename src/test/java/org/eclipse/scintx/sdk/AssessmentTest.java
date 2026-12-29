// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Assessments.Assessment;
import static org.eclipse.scintx.sdk.Artifact.ContentArtifact;
import static org.eclipse.scintx.sdk.Artifact.DigestArtifact;
import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AssessmentTest extends ClientTestSupport {
    @Test
    void assessmentPolicyConflict() throws Exception {
        var terminal = load("cases/02-clean-package.terminal.json");
        var different = (ObjectNode) terminal.required("policyReport").deepCopy();
        different.put("policyVerdict", "violated");
        start(e -> {
            boolean post = e.getRequestMethod().equals("POST");
            reply(e, post ? 202 : 200, post ? terminal : different);
        });
        var seen = new ArrayList<Assessment>();
        var failure = assertThrows(ProtocolException.class,
                () -> client.assessments().evaluate(new PurlArtifact(PURL), WAIT, seen::add));
        assertEquals(terminal.required("id").asText(), failure.submissionId);
        assertEquals(terminal, failure.submission.wire());
        assertTrue(seen.isEmpty());
        assertEquals(List.of("POST /proxy/v1/submissions", policyRequest(terminal)), calls);
    }

    @Test
    void assessmentPolicyDeadline() throws Exception {
        var behavior = load("sdk-behavior.json");
        var scenario = behavior.required("assessment-policy-deadline");
        var terminal = load(behavior.required("terminal").asText());
        var report = load(behavior.required("policyReport").asText());
        start(e -> {
            if (e.getRequestMethod().equals("POST")) {
                reply(e, 202, terminal);
            } else {
                Thread.sleep(scenario.required("policyDelayMs").asLong());
                reply(e, 200, report);
            }
        });
        var wait = new WaitOptions(Duration.ofMillis(scenario.required("deadlineMs").asLong()),
                WAIT.poll());
        var error = assertThrows(PollTimeoutException.class,
                () -> client.assessments().evaluate(
                        new PurlArtifact(behavior.required("artifact").required("purl").asText()),
                        wait));
        assertEquals(terminal.required("id").asText(), error.submissionId);
        assertEquals(terminal, error.submission.wire());
        assertEquals(List.of("POST /proxy/v1/submissions", policyRequest(terminal)), calls);
    }

    @Test
    void assessmentPolicyFailure() throws Exception {
        var behavior = load("sdk-behavior.json");
        var scenario = behavior.required("assessment-policy-failure");
        var terminal = load(behavior.required("terminal").asText());
        start(e -> {
            if (e.getRequestMethod().equals("POST")) {
                reply(e, 202, terminal);
            } else {
                reply(e, scenario.required("status").asInt(),
                        ScintxClient.jsonMapper().createObjectNode().put("title", "policy_failed"));
            }
        });
        var notified = new ArrayList<Assessment>();
        var error = assertThrows(HttpStatusException.class,
                () -> client.assessments().evaluate(
                        new PurlArtifact(behavior.required("artifact").required("purl").asText()),
                        WAIT, notified::add));
        assertEquals(scenario.required("status").asInt(), error.status);
        assertEquals(terminal.required("id").asText(), error.submissionId);
        assertEquals(terminal, error.submission.wire());
        assertEquals("policy_failed", error.problem.required("title").asText());
        assertEquals(List.of("POST /proxy/v1/submissions", policyRequest(terminal)), calls);
        assertEquals(scenario.required("callbackCount").asInt(), notified.size());
    }

    @Test
    void assessmentReceiptPreserved() throws Exception {
        var mode = new AtomicInteger();
        var reads = new AtomicInteger();
        var arrivals = Collections.synchronizedList(new ArrayList<Long>());
        start(e -> {
            arrivals.add(System.nanoTime());
            if (e.getRequestMethod().equals("POST")) {
                reads.set(0);
                reply(e, 202, snapshot("accepted"));
            } else if (reads.getAndIncrement() == 0) {
                reply(e, 200, snapshot("running"));
            } else if (mode.get() == 0) {
                reply(e, 500,
                        ScintxClient.jsonMapper().createObjectNode().put("title", "storage_error"));
            } else if (mode.get() == 1) {
                reply(e, 200, ScintxClient.jsonMapper().createObjectNode());
            } else {
                // The JDK client replays a GET that got no response bytes, which would hide
                // the SDK's own retry count. A partial body prevents that.
                e.sendResponseHeaders(200, 100);
                e.getResponseBody().write('{');
                e.getResponseBody().flush();
            }
        });
        var seen = new ArrayList<Object>();
        var input = new PurlArtifact(PURL);
        for (boolean evaluate : List.of(false, true)) {
            for (int i = 0; i < 3; i++) {
                mode.set(i);
                var failure = assertThrows(GatewayException.class, () -> {
                    if (evaluate) {
                        client.assessments().evaluate(input, WAIT, seen::add);
                    } else {
                        client.assessments().run(input, WAIT, seen::add);
                    }
                });
                assertEquals(ID, failure.submissionId);
                assertEquals(snapshot("running"), failure.submission.wire());
                assertTrue(failure.getCause() instanceof IOException);
                if (i == 0) {
                    var http = assertInstanceOf(HttpStatusException.class, failure);
                    assertEquals(500, http.status);
                    assertEquals("storage_error", http.problem.required("title").asText());
                } else if (i == 1) {
                    assertInstanceOf(ProtocolException.class, failure);
                } else {
                    assertInstanceOf(TransportException.class, failure);
                    // One running snapshot, then one failed read and its two retries.
                    assertEquals(4, reads.get());
                    // Each arrival precedes the wait it causes, so load can only widen a gap.
                    // Allow for timer granularity below the 100 ms and 200 ms delays.
                    int last = arrivals.size() - 1;
                    assertTrue(arrivals.get(last - 1) - arrivals.get(last - 2) >= 90_000_000L);
                    assertTrue(arrivals.get(last) - arrivals.get(last - 1) >= 180_000_000L);
                }
            }
        }
        assertEquals(6, calls.stream().filter(c -> c.startsWith("POST ")).count());
        assertTrue(seen.isEmpty());
    }

    @Test
    void assessmentSummaryConflict() throws Exception {
        var receipt = load("cases/02-clean-package.receipt.json");
        var summary = (ObjectNode) load("cases/02-clean-package.terminal.json");
        var policy = summary.remove("policyReport");
        var current = new AtomicReference<JsonNode>();
        start(e -> {
            if (e.getRequestMethod().equals("POST")) {
                reply(e, 202, receipt);
            } else if (e.getRequestURI().getPath().endsWith("/policy-report")) {
                reply(e, 200, policy);
            } else {
                reply(e, 200, current.get());
            }
        });
        var other = summary.deepCopy();
        ((ObjectNode) other.required("aggregateReport")).put("id", "other");
        var seen = new ArrayList<Assessment>();
        var input = new PurlArtifact(receipt.at("/artifact/purl").asText());
        for (var conflict : List.of(summary.deepCopy().put("policyVerdict", "violated"),
                summary.deepCopy().put("evidenceStatus", "partial"), other)) {
            current.set(conflict);
            var error = assertThrows(ProtocolException.class,
                    () -> client.assessments().evaluate(input, WAIT, seen::add));
            assertEquals(receipt.required("id").asText(), error.submissionId);
            assertEquals(conflict, error.submission.wire());
            assertTrue(seen.isEmpty());
        }
        current.set(summary);
        assertEquals(policy,
                client.assessments().evaluate(input, WAIT, seen::add).policyReport().wire());
        assertEquals(1, seen.size());
    }

    @Test
    void assessmentUploadDeadline() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        var base = startSlowUpload(release);
        var normal = Duration.ofMillis(300);
        var config = Config.builder(base).timeout(normal).maxRetries(0)
                .uploadTimeout(Duration.ofSeconds(3)).build();
        try (var bounded = new ScintxClient(config)) {
            var upload = ContentArtifact.of(new byte[]{1}, "file", null);
            var job = bounded.submissions().create(upload);
            assertEquals(ID, job.id());
            var error = assertThrows(RequestTimeoutException.class,
                    () -> job.waitForCompletion(WAIT));
            assertEquals(ID, error.submissionId);
            assertEquals(job.acceptedSnapshot(), error.submission);
            assertNotSame(job.acceptedSnapshot().wire(), error.submission.wire());
            release.countDown();
            var shortWait = new WaitOptions(Duration.ofMillis(350), Duration.ofMillis(1));
            var failure = assertThrows(AmbiguousSubmissionException.class,
                    () -> bounded.assessments().run(upload, shortWait));
            assertTrue(failure.getCause() instanceof java.net.http.HttpTimeoutException);
            assertEquals(List.of("POST /proxy/v1/submissions", "GET /proxy/v1/submissions/" + ID,
                    "POST /proxy/v1/submissions"), calls);
        }
    }

    @Test
    void assessmentUnusableReceipt() throws Exception {
        var input = startUnusableReceipts();
        var seen = new ArrayList<Submission>();
        for (int attempt = 1; attempt <= 4; attempt++) {
            var error = assertThrows(AmbiguousSubmissionException.class,
                    () -> client.assessments().run(input, WAIT, seen::add));
            var cause = assertInstanceOf(ProtocolException.class, error.getCause());
            assertNull(cause.submissionId);
            assertNull(cause.submission);
            assertEquals(Collections.nCopies(attempt, "POST /proxy/v1/submissions"), calls);
        }
        assertTrue(seen.isEmpty());
    }

    @Test
    void digestAndTerminalReceiptNoRedundantGet() throws Exception {
        var body = new AtomicReference<JsonNode>();
        start(e -> {
            body.set(ScintxClient.jsonMapper().readTree(e.getRequestBody()));
            reply(e, 202, snapshot("failed"));
        });
        var seen = new ArrayList<Submission>();
        var digest = new DigestArtifact("sha384", "A".repeat(96));
        assertSame(client.assessments().run(digest, WAIT, seen::add), seen.get(0));
        assertEquals("sha384", body.get().at("/artifact/digest/algorithm").asText());
        assertEquals("A".repeat(96), body.get().at("/artifact/digest/value").asText());
        assertThrows(IllegalArgumentException.class,
                () -> new DigestArtifact("md5", "a".repeat(32)));
        assertThrows(IllegalArgumentException.class, () -> new DigestArtifact("sha256", "xx"));
        assertThrows(IllegalArgumentException.class,
                () -> new DigestArtifact(null, "a".repeat(64)));
        assertThrows(IllegalArgumentException.class, () -> new DigestArtifact("sha256", null));
        assertEquals(1, calls.size());
        var failure = new IllegalStateException("consumer failure");
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> client.assessments().run(digest, WAIT, s -> {
                    throw failure;
                })));
        assertEquals(2, calls.size());
    }
}
