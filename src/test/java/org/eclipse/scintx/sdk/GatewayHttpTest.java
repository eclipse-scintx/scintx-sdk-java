// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.ContentArtifact;
import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.NoRouteToHostException;
import java.net.ProxySelector;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLParameters;
import org.junit.jupiter.api.Test;

class GatewayHttpTest extends ClientTestSupport {
    @Test
    void bearerTransport() throws Exception {
        var timeout = Duration.ofSeconds(3);
        var secure = Config.builder("https://gateway.example").token("local-token").timeout(timeout)
                .maxRetries(2).build();
        assertFalse(secure.allowInsecureHttp());
        assertFalse(secure.toString().contains("local-token"));
        for (var base : List.of("http://127.0.0.1", "http://localhost", "http://gateway.example")) {
            assertThrows(IllegalArgumentException.class, () -> Config.builder(base)
                    .token("local-token").timeout(timeout).maxRetries(2).build());
            assertFalse(Config.local(base).allowInsecureHttp());
        }
        var auth = new AtomicReference<String>();
        start(e -> {
            auth.set(e.getRequestHeaders().getFirst("Authorization"));
            reply(e, 200, snapshot("running"));
        });
        client.submissions().get(ID).fetch();
        assertEquals("Bearer local-token", auth.get());
    }

    @Test
    void emptyUrlDelimiters() {
        for (String suffix : List.of("?", "#", "?#")) {
            assertThrows(IllegalArgumentException.class,
                    () -> Config.local("https://gateway.example/proxy" + suffix));
        }
    }

    @Test
    void malformedResponse() throws Exception {
        var body = new AtomicReference<>("[]".getBytes(StandardCharsets.UTF_8));
        start(e -> {
            var bytes = body.get();
            e.sendResponseHeaders(200, bytes.length);
            e.getResponseBody().write(bytes);
        });
        assertThrows(ProtocolException.class, client::health);
        assertThrows(ProtocolException.class, client::ready);
        assertEquals(List.of("GET /proxy/healthz", "GET /proxy/readyz"), calls);
        String probe = "{\"status\":\"ok\",\"instanceId\":\"gateway\",\"version\":\"1\",\"extra\":";
        for (String token : List.of("NaN", "Infinity", "-Infinity", "1e999")) {
            body.set((probe + token + "}").getBytes(StandardCharsets.UTF_8));
            assertThrows(ProtocolException.class, client::health, token);
            assertThrows(ProtocolException.class, client::ready, token);
        }
        String validProbe = probe + "\"ok\"}";
        byte[] invalidBytes = validProbe.getBytes(StandardCharsets.UTF_8);
        invalidBytes[invalidBytes.length - 3] = (byte) 0xff;
        for (var bytes : List.of(validProbe.getBytes(StandardCharsets.UTF_16), invalidBytes)) {
            body.set(bytes);
            assertThrows(ProtocolException.class, client::health);
            assertThrows(ProtocolException.class, client::ready);
        }
        body.set(validProbe.getBytes(StandardCharsets.UTF_8));
        assertEquals("ok", client.health().required("extra").textValue());
        assertEquals("ok", client.ready().required("extra").textValue());
        var terminal = (ObjectNode) load(load("sdk-behavior.json").required("terminal").asText());
        checkSubmissionConstraints(terminal);
        for (String field : List.of("id", "status")) {
            var blank = terminal.deepCopy().put(field, " ");
            assertThrows(ProtocolException.class, () -> Submission.parse(blank));
        }
        for (String field : List.of("acceptedAt", "completedAt")) {
            for (String value : List.of("bad-time", "2026-01-01T00:00:00", "2026-02-30T00:00:00Z",
                    "2026-01-01T12:00Z", "2026-01-01T00:00:00+18:01",
                    "2026-01-01T00:00:00.1234567890Z", "0000-01-01T00:00:00Z")) {
                var invalid = terminal.deepCopy().put(field, value);
                assertThrows(ProtocolException.class, () -> Submission.parse(invalid),
                        field + " " + value);
            }
            for (String value : List.of("2026-01-01T00:00:00.123456789+00:00",
                    "2026-01-01t00:00:00z", "2026-01-01T00:00:00-18:00")) {
                var valid = terminal.deepCopy().put(field, value);
                assertEquals(valid, Submission.parse(valid).wire());
            }
        }
    }

    private static void checkSubmissionConstraints(ObjectNode terminal) throws Exception {
        var overflow = terminal.deepCopy();
        overflow.putObject("extension").putArray("nested").add(Double.POSITIVE_INFINITY);
        assertThrows(ProtocolException.class, () -> Submission.parse(overflow));
        for (String field : List.of("attempts", "interruptions")) {
            for (var invalid : List.of(terminal.deepCopy().put(field, -1),
                    terminal.deepCopy().put(field, 1.0), terminal.deepCopy().put(field, true))) {
                assertThrows(ProtocolException.class, () -> Submission.parse(invalid));
            }
            assertEquals(0, Submission.parse(terminal.deepCopy().put(field, 0)).wire()
                    .required(field).intValue());
        }
        for (String field : List.of("selected", "completed", "partial", "undetermined",
                "errored")) {
            var invalid = terminal.deepCopy();
            ((ObjectNode) invalid.required("providerSummary")).put(field, -1);
            assertThrows(ProtocolException.class, () -> Submission.parse(invalid));
        }
        for (String status : List.of("accepted", "running")) {
            for (String field : List.of("reason", "completedAt", "providerSummary",
                    "evidenceStatus", "policyVerdict", "aggregateReport", "policyReport",
                    "error")) {
                var active = snapshot(status);
                active.set(field,
                        field.equals("error")
                                ? ScintxClient.jsonMapper().valueToTree("failure")
                                : terminal.required(field));
                assertThrows(ProtocolException.class, () -> Submission.parse(active), field);
            }
        }
        var digest = ScintxClient.jsonMapper().createObjectNode();
        digest.putObject("digest").put("algorithm", "sha256").put("value", "a".repeat(64));
        var content = ScintxClient.jsonMapper().createObjectNode();
        content.putObject("contentMeta").put("sha256", "a".repeat(64)).put("sizeBytes", 0);
        var badDigest = digest.deepCopy();
        ((ObjectNode) badDigest.required("digest")).put("value", "ab");
        for (var artifact : List.of(ScintxClient.jsonMapper().createObjectNode(),
                digest.deepCopy().put("purl", PURL), digest.deepCopy().put("submittedPurl", PURL),
                ScintxClient.jsonMapper().createObjectNode().put("purl", "bad"), content,
                badDigest)) {
            var invalid = snapshot("accepted");
            invalid.set("artifact", artifact);
            assertThrows(ProtocolException.class, () -> Submission.parse(invalid));
        }
        var future = snapshot("future").put("reason", "new-reason");
        future.set("artifact", digest.put("extension", true));
        assertEquals(future, Submission.parse(future).wire());
        for (String path : List.of("/aggregateReport/artifact", "/policyReport/artifact")) {
            var invalid = terminal.deepCopy();
            ((ObjectNode) invalid.at(path)).removeAll();
            assertThrows(ProtocolException.class, () -> Submission.parse(invalid));
        }
        var duration = terminal.deepCopy();
        ((ObjectNode) duration.at("/aggregateReport/providerRuns/0")).put("durationMs", -1);
        assertThrows(ProtocolException.class, () -> Submission.parse(duration));
        var deadline = terminal.deepCopy();
        ((ObjectNode) deadline.at("/aggregateReport/policy")).put("evaluationDeadlineMs", 0);
        assertThrows(ProtocolException.class, () -> Submission.parse(deadline));
    }

    @Test
    void probeResultsPreserveExtensions() throws Exception {
        var response = ScintxClient.jsonMapper().createObjectNode().put("status", "ok")
                .put("instanceId", "gateway").put("version", "1");
        response.putObject("extra").put("revision", "next");
        var body = new AtomicReference<>(response);
        start(e -> reply(e, 200, body.get()));
        assertEquals(response, client.health());
        assertEquals(response, client.ready());
        assertEquals(List.of("GET /proxy/healthz", "GET /proxy/readyz"), calls);
        for (String field : List.of("status", "instanceId", "version")) {
            var missing = response.deepCopy();
            missing.remove(field);
            for (var invalid : List.of(missing, response.deepCopy().putNull(field),
                    response.deepCopy().put(field, 42))) {
                body.set(invalid);
                assertThrows(ProtocolException.class, client::health, field);
                if (field.equals("version")) {
                    assertEquals(invalid, client.ready());
                } else {
                    assertThrows(ProtocolException.class, client::ready, field);
                }
            }
        }
    }

    @Test
    void problemTitleFallback() throws Exception {
        var body = new AtomicReference<byte[]>();
        start(e -> {
            e.getRequestBody().readAllBytes();
            var bytes = body.get();
            e.sendResponseHeaders(422, bytes.length);
            e.getResponseBody().write(bytes);
        });
        var handle = client.submissions().get(ID);
        for (String text : List.of("{}", "{\"title\":null}", "{\"title\":422}", "busy", "",
                "a".repeat(8191), "a".repeat(8192), "a".repeat(8193))) {
            body.set(text.getBytes(StandardCharsets.UTF_8));
            var expected = ScintxClient.jsonMapper().createObjectNode().put("title", "http_error")
                    .put("status", 422);
            if (!text.isEmpty() && body.get().length <= 8192) {
                expected.put("detail", text);
            }
            var post = assertThrows(HttpStatusException.class,
                    () -> client.submissions().create(new PurlArtifact(PURL)));
            assertEquals("POST", post.method);
            assertNull(post.submissionId);
            var get = assertThrows(HttpStatusException.class, handle::fetch);
            assertEquals("GET", get.method);
            assertEquals(ID, get.submissionId);
            for (var error : List.of(post, get)) {
                assertEquals(422, error.status);
                assertEquals(expected, error.problem);
                assertNull(error.submission);
            }
        }
        body.set(new byte[]{(byte) 0xff});
        var invalid = assertThrows(HttpStatusException.class, handle::fetch);
        assertEquals(ScintxClient.jsonMapper().createObjectNode().put("title", "http_error")
                .put("status", 422), invalid.problem);
    }

    @Test
    void requestBudget() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        var base = startSlowUpload(release);
        var normal = Duration.ofMillis(300);
        assertEquals(normal,
                Config.builder(base).timeout(normal).maxRetries(0).build().uploadTimeout());
        assertThrows(IllegalArgumentException.class, () -> Config.builder(base).timeout(normal)
                .maxRetries(0).uploadTimeout(Duration.ZERO).build());
        var config = Config.builder(base).timeout(normal).maxRetries(0)
                .uploadTimeout(Duration.ofSeconds(3)).build();
        try (var bounded = new ScintxClient(config)) {
            var upload = ContentArtifact.of(new byte[]{1}, "file", null);
            var job = bounded.submissions().create(upload);
            assertEquals(ID, job.id());
            var error = assertThrows(RequestTimeoutException.class, job::fetch);
            assertEquals(ID, error.submissionId);
            assertEquals(job.acceptedSnapshot(), error.submission);
            assertNotSame(job.acceptedSnapshot().wire(), error.submission.wire());
            assertEquals(List.of("POST /proxy/v1/submissions", "GET /proxy/v1/submissions/" + ID),
                    calls);
            var probe = assertThrows(RequestTimeoutException.class, bounded::health);
            assertNull(probe.submissionId);
            assertNull(probe.submission);
            assertThrows(RequestTimeoutException.class, bounded::ready);
        } finally {
            release.countDown();
        }
    }

    @Test
    void requestTimerFollowsEarlierDeadline() throws Exception {
        start(e -> reply(e, 200, snapshot("running")));
        var config = Config.local("http://127.0.0.1:" + server.getAddress().getPort());
        var gateway = new GatewayHttp(config, GatewayHttp.defaultClient(config));
        var path = "/v1/submissions/" + ID;
        var workflow = gateway.send("GET", path, null, Constants.JSON_MEDIA_TYPE,
                GatewayHttp.deadline(config.timeout().dividedBy(2)));
        assertTrue(workflow.request().timeout().isEmpty());

        var standalone = gateway.send("GET", path, null, Constants.JSON_MEDIA_TYPE, Long.MAX_VALUE);
        var timer = standalone.request().timeout().orElseThrow();
        assertTrue(timer.compareTo(config.timeout()) <= 0);
        assertEquals(List.of("GET " + path, "GET " + path), calls);
    }

    @Test
    void requestMetadata() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> Config.builder("https://gateway.example")
                .token("").timeout(Duration.ofSeconds(1)).maxRetries(0).build());
        for (String token : List.of("local token", " local-token", "local\ttoken", "t\u00f6ken")) {
            assertThrows(IllegalArgumentException.class,
                    () -> Config.builder("https://gateway.example").token(token).build());
        }
        var agent = new AtomicReference<String>();
        var accept = new AtomicReference<String>();
        var multipart = new AtomicReference<String>();
        var hint = new AtomicReference<>("Sun, 06 Nov 1994 08:49:37 GMT");
        start(e -> {
            agent.set(e.getRequestHeaders().getFirst("User-Agent"));
            accept.set(e.getRequestHeaders().getFirst("Accept"));
            if (e.getRequestMethod().equals("POST")) {
                multipart
                        .set(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                reply(e, 202, snapshot("accepted"));
            } else {
                e.getResponseHeaders().set("Retry-After", hint.get());
                reply(e, 409, ScintxClient.jsonMapper().createObjectNode().put("title",
                        "report_not_ready"));
            }
        });
        var upload = ContentArtifact.of(new byte[]{1}, "sample\"file", null);
        var job = client.submissions().create(upload);
        var expectedVersion = System.getProperty("scintx.expectedVersion");
        assertEquals(expectedVersion, Scintx.VERSION);
        assertThrows(NoSuchFieldException.class, () -> ScintxClient.class.getField("VERSION"));
        assertEquals("scintx-java/" + expectedVersion, agent.get());
        assertEquals("application/json", accept.get());
        assertTrue(multipart.get().contains("filename=\"sample%22file\""));
        assertEquals(Duration.ZERO, assertThrows(PolicyReportPendingException.class,
                job::fetchPolicyReport).retryAfter);
        hint.set("Tue, 15 Dec 1998 15:00:00 GMT");
        assertEquals(Duration.ZERO, assertThrows(PolicyReportPendingException.class,
                job::fetchPolicyReport).retryAfter);
        hint.set("999999");
        assertEquals(Duration.ofSeconds(999999), assertThrows(PolicyReportPendingException.class,
                job::fetchPolicyReport).retryAfter);
        for (String value : List.of("invalid", "-1", "1234567", "Sun, 6 Nov 1994 08:49:37 GMT",
                "15 Dec 1998 15:00:00 GMT", "Tue, 15 Dec 1998 15:00:00 +0000",
                "Mon, 15 Dec 1998 15:00:00 GMT", "Sat, 31 Feb 1998 15:00:00 GMT")) {
            hint.set(value);
            assertEquals(Duration.ofSeconds(1), assertThrows(PolicyReportPendingException.class,
                    job::fetchPolicyReport).retryAfter);
        }
        assertThrows(IllegalArgumentException.class,
                () -> ContentArtifact.of(new byte[]{1}, "a".repeat(253) + "\"", null));
    }

    @Test
    void responseLimits() throws Exception {
        var step = new AtomicInteger();
        start(e -> {
            int request = step.getAndIncrement();
            if (request < 3) {
                e.sendResponseHeaders(200, 0);
                var data = snapshot("completed").toString().getBytes(StandardCharsets.UTF_8);
                e.getResponseBody().write(data);
                int padding = 16 * 1024 * 1024 + request - 1 - data.length;
                var chunk = new byte[8192];
                java.util.Arrays.fill(chunk, (byte) ' ');
                for (int left = padding; left > 0; left -= chunk.length) {
                    e.getResponseBody().write(chunk, 0, Math.min(left, chunk.length));
                }
            } else if (request == 3) {
                reply(e, 400, ScintxClient.jsonMapper().createObjectNode().put("title", "too_big")
                        .put("detail", "A".repeat(8192)));
            } else if (request == 4) {
                reply(e, 422,
                        ScintxClient.jsonMapper().createObjectNode()
                                .put("title", "validation_failed").put("status", 422)
                                .put("detail", "Invalid artifact"));
            } else {
                e.sendResponseHeaders(400, 1);
                e.getResponseBody().write('{');
            }
        });
        var handle = client.submissions().get(ID);
        // The byte limit is inclusive, including whitespace after the complete
        // document.
        assertEquals("completed", handle.fetch().statusText());
        assertEquals("completed", handle.fetch().statusText());
        var failure = assertThrows(ProtocolException.class, handle::fetch);
        assertEquals(ID, failure.submissionId);
        assertTrue(failure.getMessage().contains("16 MiB"));
        var large = assertThrows(HttpStatusException.class, handle::fetch);
        assertEquals(400, large.status);
        assertEquals("http_error", large.problem.required("title").asText());
        assertFalse(large.problem.has("detail"));
        var validation = assertThrows(HttpStatusException.class, handle::fetch);
        assertEquals(422, validation.status);
        assertEquals("Invalid artifact", validation.problem.required("detail").asText());
        var invalid = assertThrows(HttpStatusException.class, handle::fetch);
        assertEquals(ScintxClient.jsonMapper().createObjectNode().put("title", "http_error")
                .put("status", 400).put("detail", "{"), invalid.problem);
        assertEquals(6, calls.size());
    }

    @Test
    void retryContract() throws Exception {
        var redirect = new AtomicInteger(302);
        start(e -> {
            e.getRequestBody().readAllBytes();
            if (calls.size() <= 2 || calls.size() == 4) {
                e.getResponseHeaders().set("Retry-After", calls.size() == 2 ? "1000000" : "0");
                reply(e, 503,
                        ScintxClient.jsonMapper().createObjectNode().put("title", "shutting_down"));
            } else if (calls.size() == 3) {
                reply(e, 200, snapshot("accepted"));
            } else if (redirect.get() == 0) {
                e.sendResponseHeaders(200, 100);
                e.getResponseBody().write('{');
                // Deliver a partial body before disconnecting so the JDK sees the response.
                e.getResponseBody().flush();
            } else {
                e.getResponseHeaders().set("Location", "/unexpected");
                reply(e, redirect.get(), ScintxClient.jsonMapper().createObjectNode());
            }
        });
        var handle = client.submissions().get(ID);
        var get = "GET /proxy/v1/submissions/" + ID;
        var post = "POST /proxy/v1/submissions";
        assertEquals("accepted", handle.fetch().statusText());
        assertEquals(List.of(get, get, get), calls);
        assertEquals(503, assertThrows(HttpStatusException.class,
                () -> client.submissions().create(new PurlArtifact(PURL))).status);
        assertEquals(List.of(get, get, get, post), calls);
        assertEquals(302, assertThrows(HttpStatusException.class, handle::fetch).status);
        assertEquals(List.of(get, get, get, post, get), calls);
        assertEquals(302, assertThrows(HttpStatusException.class,
                () -> client.submissions().create(new PurlArtifact(PURL))).status);
        assertEquals(List.of(get, get, get, post, get, post), calls);
        redirect.set(307);
        assertEquals(307, assertThrows(HttpStatusException.class, handle::fetch).status);
        assertEquals(307, assertThrows(HttpStatusException.class,
                () -> client.submissions().create(new PurlArtifact(PURL))).status);
        assertEquals(List.of(get, get, get, post, get, post, get, post), calls);
        redirect.set(0);
        var base = "http://127.0.0.1:" + server.getAddress().getPort() + "/proxy";
        var defaults = Config.local(base);
        assertEquals(Duration.ofSeconds(10), defaults.timeout());
        assertEquals(defaults.timeout(), defaults.uploadTimeout());
        assertEquals(2, defaults.maxRetries());
        assertFalse(defaults.allowInsecureHttp());
        assertEquals(5, Config.builder(base).timeout(defaults.timeout()).maxRetries(5).build()
                .maxRetries());
        try (var shortBudget = new ScintxClient(
                Config.builder(base).timeout(Duration.ofMillis(50)).maxRetries(2).build())) {
            var failure = assertThrows(TransportException.class,
                    shortBudget.submissions().get(ID)::fetch);
            assertEquals(ID, failure.submissionId);
            assertInstanceOf(java.io.IOException.class, failure.getCause());
            assertEquals(List.of(get, get, get, post, get, post, get, post, get), calls);
        }
        try (var probes = new ScintxClient(
                Config.builder(base).timeout(Duration.ofSeconds(2)).maxRetries(0).build())) {
            var failure = assertThrows(TransportException.class, probes::health);
            assertInstanceOf(java.io.IOException.class, failure.getCause());
            assertNull(failure.submissionId);
            assertNull(failure.submission);
            assertThrows(TransportException.class, probes::ready);
        }
        assertThrows(IllegalArgumentException.class,
                () -> Config.local("https://user@gateway.example"));
        assertThrows(IllegalArgumentException.class, () -> Config.builder("https://gateway.example")
                .timeout(Duration.ofSeconds(1)).maxRetries(6).build());
        for (var policy : List.of(HttpClient.Redirect.ALWAYS, HttpClient.Redirect.NORMAL)) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ScintxClient(Config.local("https://gateway.example"),
                            HttpClient.newBuilder().followRedirects(policy).build()));
        }
    }

    @Test
    void readRetryLimit() throws Exception {
        var status = new AtomicInteger();
        start(e -> {
            e.getResponseHeaders().set("Retry-After", "0");
            reply(e, status.get(),
                    ScintxClient.jsonMapper().createObjectNode().put("title", "unavailable"));
        });
        var base = "http://127.0.0.1:" + server.getAddress().getPort() + "/proxy";
        for (int retries : List.of(0, 2)) {
            try (var sdk = new ScintxClient(Config.builder(base).maxRetries(retries).build())) {
                for (int code : List.of(429, 502, 503, 504, 500, 501, 404)) {
                    status.set(code);
                    calls.clear();
                    var error = assertThrows(HttpStatusException.class,
                            sdk.submissions().get(ID)::fetch);
                    assertEquals(code, error.status);
                    boolean retryable = List.of(429, 502, 503, 504).contains(code);
                    assertEquals(retryable ? retries + 1 : 1, calls.size(), "HTTP " + code);
                }
            }
        }
    }

    @Test
    void abandonedReadCancelsTheTransfer() throws Exception {
        start(e -> reply(e, 200, snapshot("running")));
        var config = Config.builder("http://127.0.0.1:" + server.getAddress().getPort() + "/proxy")
                .maxRetries(0).build();
        var http = new DispatchClient();
        try (var sdk = new ScintxClient(config, http)) {
            var handle = sdk.submissions().get(ID);
            http.interruptWait = true;
            var interrupted = assertThrows(PollInterruptedException.class, handle::fetch);
            assertEquals(ID, interrupted.submissionId);
            assertTrue(http.transfer.isCancelled());
            http.interruptWait = false;
            var expired = assertThrows(RequestTimeoutException.class, handle::fetch);
            assertEquals(ID, expired.submissionId);
            assertTrue(http.transfer.isCancelled());
            assertEquals(2, http.attempts);
        }
    }

    @Test
    void createDispatchOutcomes() throws Exception {
        checkPreparationBudget();
        var input = new PurlArtifact(PURL);
        var http = new DispatchClient();
        start(e -> {
            e.getRequestBody().readAllBytes();
            reply(e, 202, snapshot("accepted"));
        });
        var config = Config.local("http://127.0.0.1:" + server.getAddress().getPort() + "/proxy");
        try (var sdk = new ScintxClient(config, http)) {
            var api = sdk.submissions();
            var deadline = assertThrows(PollTimeoutException.class,
                    () -> api.create(input, System.nanoTime() - 1));
            assertNull(deadline.submissionId);
            assertNull(deadline.submission);
            assertEquals(0, http.attempts);
            for (var error : List.of(new UnknownHostException(), new NoRouteToHostException(),
                    new SSLHandshakeException("certificate"))) {
                http.failure = error;
                var transport = assertThrows(TransportException.class, () -> api.create(input));
                assertEquals(error, transport.getCause());
            }
            http.failure = new HttpConnectTimeoutException("connect");
            var timeout = assertThrows(RequestTimeoutException.class, () -> api.create(input));
            assertEquals(http.failure, timeout.getCause());
            assertNull(timeout.submissionId);
            http.failure = new HttpTimeoutException("response");
            var uncertain = assertThrows(AmbiguousSubmissionException.class,
                    () -> api.create(input));
            assertEquals(http.failure, uncertain.getCause());
            assertNull(uncertain.submissionId);
            assertNull(uncertain.submission);
            assertEquals(5, http.attempts);
            assertTrue(calls.isEmpty());

            // The same exception types are inconclusive once the body has been sent.
            http.dispatchBeforeFailure = true;
            for (var error : List.of(new UnknownHostException(), new SSLHandshakeException("late"),
                    new HttpConnectTimeoutException("late"))) {
                http.failure = error;
                var late = assertThrows(AmbiguousSubmissionException.class,
                        () -> api.create(input));
                assertEquals(error, late.getCause());
                assertNull(late.submissionId);
                assertNull(late.submission);
            }
            assertEquals(8, http.attempts);
            assertEquals(java.util.Collections.nCopies(3, "POST /proxy/v1/submissions"), calls);
        }
        assertFalse(http.closed);
    }

    private static void checkPreparationBudget() throws Exception {
        var http = new DispatchClient();
        http.failure = new IOException("Unexpected dispatch");
        var config = Config.builder("https://gateway.example").timeout(Duration.ofMillis(1))
                .uploadTimeout(Duration.ofMillis(2)).build();
        var gateway = new GatewayHttp(config, http);
        var submissions = new Submissions(
                new GeneratedOperations((method, path, body, type, end) -> {
                    // Hold the prepared body until both budgets have elapsed. A timer started at
                    // transport handoff would charge the later workflow deadline instead.
                    long handoff = GatewayHttp
                            .deadline(config.timeout().plus(config.uploadTimeout()));
                    long remaining;
                    while ((remaining = handoff - System.nanoTime()) > 0) {
                        TimeUnit.NANOSECONDS.sleep(remaining);
                    }
                    return gateway.send(method, path, body, type, Math.min(end, handoff));
                }));
        for (var input : List.of(new PurlArtifact(PURL),
                ContentArtifact.of(new byte[]{1}, "file", null))) {
            var request = assertThrows(RequestTimeoutException.class,
                    () -> submissions.create(input));
            assertNull(request.submissionId);
            assertNull(request.submission);
            var workflow = assertThrows(PollTimeoutException.class,
                    () -> submissions.create(input, System.nanoTime() - 1));
            assertNull(workflow.submissionId);
            assertNull(workflow.submission);
        }
        assertEquals(0, http.attempts);
    }

    @Test
    void validatedReceipt() throws Exception {
        start(e -> reply(e, 202, snapshot("accepted")));
        var config = Config.local("http://127.0.0.1:" + server.getAddress().getPort() + "/proxy");
        var http = new DispatchClient();
        try (var sdk = new ScintxClient(config, http)) {
            var input = new PurlArtifact(PURL);
            for (boolean interrupted : List.of(true, false)) {
                http.interruptWait = interrupted;
                try {
                    http.completeReceipt = true;
                    var receipt = sdk.submissions().create(input);
                    assertEquals(ID, receipt.id());
                    assertEquals(ID, receipt.acceptedSnapshot().id());
                    assertFalse(http.transfer.isCancelled());
                    assertEquals(interrupted, Thread.interrupted());

                    http.completeReceipt = false;
                    var uncertain = assertThrows(AmbiguousSubmissionException.class,
                            () -> sdk.submissions().create(input));
                    if (interrupted) {
                        assertInstanceOf(InterruptedException.class, uncertain.getCause());
                    } else {
                        assertInstanceOf(HttpTimeoutException.class, uncertain.getCause());
                    }
                    assertNull(uncertain.submissionId);
                    assertNull(uncertain.submission);
                    assertTrue(http.transfer.isCancelled());
                    assertEquals(interrupted, Thread.currentThread().isInterrupted());
                } finally {
                    Thread.interrupted();
                }
            }
            assertEquals(4, http.attempts);
            assertEquals(java.util.Collections.nCopies(4, "POST /proxy/v1/submissions"), calls);
        }
    }

    @Test
    void gatewayCatchScope() {
        for (var type : List.of(HttpStatusException.class, TransportException.class,
                ProtocolException.class, AmbiguousSubmissionException.class,
                UnsupportedStateException.class, PollTimeoutException.class,
                PolicyReportPendingException.class)) {
            assertTrue(GatewayException.class.isAssignableFrom(type), type.getSimpleName());
        }
        assertFalse(GatewayException.class.isAssignableFrom(RequestTimeoutException.class));
        assertFalse(GatewayException.class.isAssignableFrom(PollInterruptedException.class));
        assertTrue(HttpTimeoutException.class.isAssignableFrom(RequestTimeoutException.class));
        assertTrue(InterruptedException.class.isAssignableFrom(PollInterruptedException.class));
    }

    @Test
    void consumerMapperCannotChangeGatewayValidation() throws Exception {
        var data = (snapshot("completed").toString() + " {}").getBytes(StandardCharsets.UTF_8);
        start(e -> {
            e.sendResponseHeaders(200, data.length);
            e.getResponseBody().write(data);
        });
        var strict = DeserializationFeature.FAIL_ON_TRAILING_TOKENS;
        var mapper = ScintxClient.jsonMapper().disable(strict);
        assertEquals(ID, mapper.readTree(data).required("id").asText());
        assertTrue(ScintxClient.jsonMapper().isEnabled(strict));
        assertThrows(ProtocolException.class, client.submissions().get(ID)::fetch);
    }

    /** Inject transport outcomes without DNS, certificates, or wall-clock races. */
    static final class DispatchClient extends HttpClient implements AutoCloseable {
        private final HttpClient delegate = HttpClient.newHttpClient();
        IOException failure;
        long holdFailureMillis;
        boolean raceTimeout;
        private boolean dispatchBeforeFailure;
        private boolean interruptWait;
        private boolean completeReceipt;
        private CompletableFuture<?> transfer;
        int attempts;
        private boolean closed;

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                HttpResponse.BodyHandler<T> handler) {
            attempts++;
            if (failure != null) {
                if (holdFailureMillis > 0) {
                    try {
                        Thread.sleep(holdFailureMillis);
                    } catch (InterruptedException ex) {
                        throw new AssertionError(ex);
                    }
                }
                if (raceTimeout) {
                    var done = new CompletableFuture<HttpResponse<T>>() {
                        @Override
                        public HttpResponse<T> get(long timeout, TimeUnit unit)
                                throws TimeoutException {
                            throw new TimeoutException("Wait expired before observing failure");
                        }
                    };
                    done.completeExceptionally(failure);
                    return done;
                }
                if (dispatchBeforeFailure) {
                    return delegate.sendAsync(request, handler)
                            .thenCompose(ignored -> CompletableFuture.failedFuture(failure));
                }
                return CompletableFuture.failedFuture(failure);
            }
            // Model a timed wait that lost the race with either the response or
            // cancellation.
            var result = new CompletableFuture<HttpResponse<T>>() {
                @Override
                public HttpResponse<T> get(long timeout, TimeUnit unit)
                        throws InterruptedException, TimeoutException {
                    if (interruptWait) {
                        throw new InterruptedException("Interrupted while waiting for receipt");
                    }
                    throw new TimeoutException("Timed out while waiting for receipt");
                }
            };
            try {
                var response = delegate.send(request, handler);
                if (completeReceipt) {
                    result.complete(response);
                }
            } catch (IOException | InterruptedException ex) {
                throw new AssertionError(ex);
            }
            transfer = result;
            return result;
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> push) {
            throw new AssertionError("Unexpected push request");
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            throw new AssertionError("Unexpected synchronous request");
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return Optional.empty();
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            return delegate.sslContext();
        }

        @Override
        public SSLParameters sslParameters() {
            return delegate.sslParameters();
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
