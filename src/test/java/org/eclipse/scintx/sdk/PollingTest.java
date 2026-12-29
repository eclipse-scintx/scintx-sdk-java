// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import static org.eclipse.scintx.sdk.Submission.SubmissionStatus;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.http.HttpConnectTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PollingTest extends ClientTestSupport {
    @Test
    void pollingResume() throws Exception {
        var behavior = load("sdk-behavior.json");
        var scenario = behavior.required("polling-resume");
        var receipt = load(scenario.required("receipt").asText());
        var running = ((ObjectNode) receipt.deepCopy()).put("status", "running");
        var terminal = load(behavior.required("terminal").asText());
        var report = load(behavior.required("policyReport").asText());
        var problem = load("cases/policy-report-not-found.problem.json");
        start(e -> {
            switch (calls.size()) {
                case 1 -> reply(e, 202, receipt);
                case 2 -> reply(e, 200, running);
                case 3 -> reply(e, 200, terminal);
                case 4 -> reply(e, 200, report);
                default -> reply(e, problem.required("status").asInt(), problem);
            }
        });

        var input = new PurlArtifact(behavior.required("artifact").required("purl").asText());
        String savedId = client.submissions().create(input).id();
        client.close();
        assertEquals(receipt.required("id").asText(), savedId);
        try (var restarted = newClient()) {
            var handle = restarted.submissions().get(savedId);
            assertEquals(scenario.required("createCount").asInt(), calls.size());
            var seen = new ArrayList<Submission>();
            var result = handle.waitForCompletion(WAIT, seen::add);
            assertEquals(savedId, result.id());
            assertEquals(scenario.required("expectedStatus").asText(), result.statusText());
            assertEquals(1, seen.size());
            assertSame(result, seen.get(0));
            var policy = handle.fetchPolicyReport();
            assertEquals(savedId, policy.submissionId());
            assertEquals(scenario.required("expectedVerdict").asText(),
                    policy.policyVerdict().wireValue());
            assertEquals(result.policyReport().orElseThrow(), policy);

            String missing = "submission-" + "b".repeat(32);
            var error = assertThrows(HttpStatusException.class,
                    () -> restarted.submissions().get(missing).waitForCompletion(WAIT, seen::add));
            assertEquals(404, error.status);
            assertEquals(problem, error.problem);
            assertEquals(missing, error.submissionId);
            assertNull(error.submission);
            Thread.currentThread().interrupt();
            try {
                var cancelled = assertThrows(PollInterruptedException.class, () -> restarted
                        .submissions().get(missing).waitForCompletion(WAIT, seen::add));
                assertEquals(missing, cancelled.submissionId);
                assertNull(cancelled.submission);
            } finally {
                Thread.interrupted();
            }
            assertEquals(1, seen.size());
            String read = "GET /proxy/v1/submissions/";
            assertEquals(List.of("POST /proxy/v1/submissions", read + savedId, read + savedId,
                    policyRequest(terminal), read + missing), calls);
        }
    }

    @Test
    void resumedDeadline() throws Exception {
        start(e -> {
            Thread.sleep(500);
            reply(e, 200, snapshot("completed"));
        });
        var base = "http://127.0.0.1:" + server.getAddress().getPort() + "/proxy";
        var config = Config.builder(base).timeout(Duration.ofSeconds(2)).maxRetries(0).build();
        try (var resumed = new ScintxClient(config)) {
            var seen = new ArrayList<Submission>();
            var wait = new WaitOptions(Duration.ofMillis(100), Duration.ofMillis(1));
            var error = assertThrows(PollTimeoutException.class,
                    () -> resumed.submissions().get(ID).waitForCompletion(wait, seen::add));
            assertEquals(ID, error.submissionId);
            assertNull(error.submission);
            assertTrue(seen.isEmpty());
            assertEquals(List.of("GET /proxy/v1/submissions/" + ID), calls);
        }
    }

    @Test
    void invalidPollingBounds() throws Exception {
        assertEquals(Duration.ofSeconds(30), WaitOptions.defaults().deadline());
        assertEquals(Duration.ofMillis(150), WaitOptions.defaults().poll());
        start(e -> reply(e, 200, snapshot("completed")));
        var job = client.submissions().get(ID);
        var seen = new ArrayList<Submission>();
        assertThrows(IllegalArgumentException.class,
                () -> job.waitForCompletion(new WaitOptions(Duration.ZERO, Duration.ofMillis(1)),
                        seen::add));
        assertThrows(IllegalArgumentException.class,
                () -> job.waitForCompletion(new WaitOptions(Duration.ofMillis(100), Duration.ZERO),
                        seen::add));
        assertTrue(calls.isEmpty());
        assertTrue(seen.isEmpty());
    }

    @Test
    void receiptIsolation() throws Exception {
        var receipt = load("cases/02-clean-package.receipt.json");
        var terminal = load("cases/02-clean-package.terminal.json");
        start(e -> {
            if (e.getRequestMethod().equals("POST")) {
                reply(e, 202, receipt);
            } else {
                reply(e, 200, terminal);
            }
        });
        var job = client.submissions()
                .create(new PurlArtifact(receipt.at("/artifact/purl").asText()));
        var exposed = (ObjectNode) job.acceptedSnapshot().wire();
        exposed.put("status", "completed");
        ((ObjectNode) exposed.required("artifact")).put("purl", "edited");
        assertEquals(receipt, job.acceptedSnapshot().wire());
        assertNotSame(exposed, job.acceptedSnapshot().wire());
        var seen = new ArrayList<Submission>();
        var result = job.waitForCompletion(WAIT, seen::add);
        assertEquals(List.of("POST /proxy/v1/submissions", "GET /proxy/v1/submissions/" + job.id()),
                calls);
        assertEquals(terminal, result.wire());
        assertEquals(List.of(result), seen);
        assertEquals(receipt, job.acceptedSnapshot().wire());
    }

    @Test
    void terminalDeadline() throws Exception {
        start(e -> reply(e, 202, snapshot("completed")));
        var job = client.submissions().create(new PurlArtifact(PURL));
        var seen = new ArrayList<Submission>();
        var error = assertThrows(PollTimeoutException.class,
                () -> Polling.waitUntil(job, WAIT, System.nanoTime() - 1, seen::add));
        assertEquals(job.id(), error.submissionId);
        assertEquals(job.acceptedSnapshot(), error.submission);
        assertTrue(error.submission.isTerminal());
        assertTrue(seen.isEmpty());
        assertEquals(List.of("POST /proxy/v1/submissions"), calls);
    }

    @Test
    void oneShotAndWaiterLifecycle() throws Exception {
        var data = new AtomicReference<JsonNode>();
        start(e -> reply(e, 200, data.get()));
        var seen = new ArrayList<Submission>();
        var h = client.submissions().get(ID);
        for (String state : List.of("accepted", "running", "future")) {
            data.set(snapshot(state));
            assertEquals(state, h.fetch(seen::add).statusText());
            assertTrue(seen.isEmpty());
        }
        var unknown = assertThrows(UnsupportedStateException.class,
                () -> h.waitForCompletion(WAIT, seen::add));
        assertEquals("future", unknown.submission.statusText());
        assertEquals(SubmissionStatus.UNKNOWN, unknown.submission.status());
        for (String state : List.of("completed", "partial", "failed")) {
            data.set(snapshot(state));
            var terminal = h.waitForCompletion(WAIT, seen::add);
            assertSame(terminal, seen.get(seen.size() - 1));
        }
        for (JsonNode bad : List.of(snapshot("completed").put("id", "other"), snapshot(""),
                snapshot("running").put("status", 12), snapshot("running").putNull("status"),
                snapshot("running").without("status"), snapshot("completed").without("artifact"),
                snapshot("running").put("schemaVersion", "2"))) {
            data.set(bad);
            assertThrows(ProtocolException.class, h::fetch);
            assertThrows(ProtocolException.class, () -> h.fetch(seen::add));
        }
        assertEquals(3, seen.size());
    }

    @Test
    void createWaitRebindAndEmbeddedReports() throws Exception {
        var body = new AtomicReference<JsonNode>();
        var token = new AtomicReference<String>();
        var reads = new AtomicInteger();
        start(e -> {
            token.set(e.getRequestHeaders().getFirst("Authorization"));
            if (e.getRequestMethod().equals("POST")) {
                body.set(ScintxClient.jsonMapper().readTree(e.getRequestBody()));
                e.getResponseHeaders().set("Location", "/v1/submissions/" + ID);
                reply(e, 202, snapshot("accepted"));
            } else {
                reply(e, 200, snapshot(reads.getAndIncrement() == 0 ? "running" : "partial"));
            }
        });
        var h = client.submissions().create(new PurlArtifact(PURL));
        assertEquals("Bearer local-token", token.get());
        assertEquals("{\"artifact\":{\"purl\":\"" + PURL + "\"}}", body.get().toString());
        assertEquals("/v1/submissions/" + ID, h.location());
        assertEquals(SubmissionStatus.ACCEPTED, h.acceptedSnapshot().status());
        var observed = new ArrayList<Submission>();
        var result = h.waitForCompletion(WAIT, observed::add);
        assertSame(result, observed.get(0));
        assertEquals(1, observed.size());
        assertEquals(SubmissionStatus.PARTIAL, result.status());
        assertTrue(result.isTerminal());
        assertTrue(result.reports().isEmpty());
        assertEquals(42, result.wire().path("futureField").asInt());
        assertEquals(3, calls.size());
        var rebound = client.submissions().get(ID);
        assertEquals(3, calls.size());
        assertSame(rebound.fetch(observed::add), observed.get(1));
        assertEquals(
                List.of("POST /proxy/v1/submissions", "GET /proxy/v1/submissions/" + ID,
                        "GET /proxy/v1/submissions/" + ID, "GET /proxy/v1/submissions/" + ID),
                calls);
    }

    @Test
    void minimumPollBackoff() {
        long delay = 1;
        for (long expected : List.of(2L, 3L, 4L, 5L, 7L)) {
            delay = Polling.nextDelayMillis(delay);
            assertEquals(expected, delay);
        }
        assertEquals(210, Polling.nextDelayMillis(150));
        assertEquals(2000, Polling.nextDelayMillis(1900));
        assertEquals(2000, Polling.nextDelayMillis(2000));
    }

    @Test
    void pollDelaysGrowBetweenReads() throws Exception {
        var arrivals = Collections.synchronizedList(new ArrayList<Long>());
        start(e -> {
            arrivals.add(System.nanoTime());
            reply(e, 200, snapshot(arrivals.size() == 5 ? "completed" : "running"));
        });
        client.submissions().get(ID)
                .waitForCompletion(new WaitOptions(Duration.ofSeconds(20), Duration.ofMillis(100)));
        assertEquals(5, arrivals.size());
        // Each arrival precedes the delay it causes, so load can only widen a gap.
        // Allow for timer granularity below the expected delays.
        var delays = List.of(100, 140, 196, 274);
        for (int i = 0; i < delays.size(); i++) {
            long gap = arrivals.get(i + 1) - arrivals.get(i);
            assertTrue(gap >= delays.get(i) * 900_000L, "delay " + i + " was " + gap + " ns");
        }
    }

    @Test
    void initialPollDelayIsCapped() throws Exception {
        start(e -> reply(e, 200, snapshot(calls.size() == 1 ? "running" : "completed")));
        // An uncapped first delay would use up the whole deadline.
        var wait = new WaitOptions(Duration.ofSeconds(20), Duration.ofHours(1));
        assertEquals("completed",
                client.submissions().get(ID).waitForCompletion(wait).statusText());
        assertEquals(2, calls.size());
    }

    @Test
    void getRetryAfterDeadlineInterruptAndCallbackFailure() throws Exception {
        var mode = new AtomicReference<>("retry");
        start(e -> {
            switch (mode.get()) {
                case "retry" -> {
                    mode.set("ok");
                    e.getResponseHeaders().set("Retry-After", "0");
                    reply(e, 503, snapshot("failed"));
                }
                case "slow" -> {
                    e.getResponseHeaders().set("Retry-After", "3600");
                    reply(e, 429, snapshot("running"));
                }
                case "receipt" -> reply(e, 202, snapshot("accepted"));
                default -> reply(e, 200, snapshot("completed"));
            }
        });
        var h = client.submissions().get(ID);
        var handlerError = new IllegalStateException();
        assertSame(handlerError, assertThrows(IllegalStateException.class, () -> h.fetch(s -> {
            throw handlerError;
        })));
        assertEquals(2, calls.size());
        mode.set("slow");
        assertEquals("3600", assertThrows(HttpStatusException.class, h::fetch).retryAfter);
        mode.set("receipt");
        var receipt = client.submissions().create(new PurlArtifact(PURL));
        var seen = new ArrayList<Submission>();
        // The deadline shortens the poll delay, which would take two seconds on its own.
        var timed = assertTimeout(Duration.ofMillis(1500),
                () -> assertThrows(PollTimeoutException.class, () -> receipt.waitForCompletion(
                        new WaitOptions(Duration.ofMillis(25), Duration.ofSeconds(2)), seen::add)));
        assertEquals(ID, timed.submissionId);
        assertEquals(receipt.acceptedSnapshot(), timed.submission);
        assertNotSame(receipt.acceptedSnapshot().wire(), timed.submission.wire());
        ((ObjectNode) timed.submission.wire()).put("status", "failed");
        assertEquals("accepted", receipt.acceptedSnapshot().statusText());
        assertEquals(4, calls.size());
        Thread.currentThread().interrupt();
        try {
            var cancelled = assertThrows(PollInterruptedException.class,
                    () -> receipt.waitForCompletion(seen::add));
            assertEquals(ID, cancelled.submissionId);
            assertEquals(receipt.acceptedSnapshot(), cancelled.submission);
            assertNotSame(receipt.acceptedSnapshot().wire(), cancelled.submission.wire());
        } finally {
            Thread.interrupted();
        }
        assertTrue(seen.isEmpty());
    }

    @Test
    void deadlineBoundsIncompleteResponseBody() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        start(e -> {
            e.sendResponseHeaders(200, 100);
            e.getResponseBody().write('{');
            e.getResponseBody().flush();
            release.await(5, java.util.concurrent.TimeUnit.SECONDS);
        });
        try {
            var h = client.submissions().get(ID);
            var wait = new WaitOptions(Duration.ofMillis(650), Duration.ofMillis(1));
            var seen = new ArrayList<Submission>();
            assertTimeout(Duration.ofSeconds(2), () -> assertThrows(PollTimeoutException.class,
                    () -> h.waitForCompletion(wait, seen::add)));
            assertEquals(1, calls.size());
            assertTrue(seen.isEmpty());
        } finally {
            release.countDown();
        }
    }

    @Test
    void timeoutPrecedence() throws Exception {
        var http = new GatewayHttpTest.DispatchClient();
        var input = new PurlArtifact(PURL);
        var callbacks = new ArrayList<Submission>();
        // Initialize serialization and request classes before measuring the race.
        var warm = new GatewayHttpTest.DispatchClient();
        warm.failure = new java.net.UnknownHostException();
        try (var sdk = new ScintxClient(Config.local("https://gateway.example"), warm)) {
            assertThrows(TransportException.class, () -> sdk.submissions().create(input));
        }
        var shortBudget = Duration.ofMillis(150);
        var longBudget = Duration.ofMillis(300);
        http.failure = new HttpConnectTimeoutException("connection attempt expired");
        http.holdFailureMillis = 350;
        for (boolean race : List.of(false, true)) {
            http.raceTimeout = race;
            for (boolean requestFirst : List.of(true, false)) {
                var config = Config.builder("https://gateway.example")
                        .timeout(requestFirst ? shortBudget : longBudget).build();
                var options = new WaitOptions(requestFirst ? longBudget : shortBudget, WAIT.poll());
                try (var sdk = new ScintxClient(config, http)) {
                    if (requestFirst) {
                        var error = assertThrows(RequestTimeoutException.class,
                                () -> sdk.assessments().run(input, options, callbacks::add));
                        assertSame(http.failure, error.getCause());
                        assertNull(error.submissionId);
                        assertNull(error.submission);
                    } else {
                        var error = assertThrows(PollTimeoutException.class,
                                () -> sdk.assessments().run(input, options, callbacks::add));
                        assertSame(http.failure, error.getCause());
                        assertNull(error.submissionId);
                        assertNull(error.submission);
                    }
                    if (!race) {
                        var handle = sdk.submissions().get(ID);
                        if (requestFirst) {
                            var error = assertThrows(RequestTimeoutException.class,
                                    () -> handle.waitForCompletion(options, callbacks::add));
                            assertSame(http.failure, error.getCause());
                            assertEquals(ID, error.submissionId);
                            assertNull(error.submission);
                        } else {
                            var error = assertThrows(PollTimeoutException.class,
                                    () -> handle.waitForCompletion(options, callbacks::add));
                            assertSame(http.failure, error.getCause());
                            assertEquals(ID, error.submissionId);
                            assertNull(error.submission);
                        }
                    }
                }
            }
        }
        assertEquals(6, http.attempts);
        assertTrue(callbacks.isEmpty());
    }
}
