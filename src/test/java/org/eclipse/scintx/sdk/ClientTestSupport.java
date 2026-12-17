// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.AfterEach;

abstract class ClientTestSupport {
    private static final Path VECTORS = Path
            .of(System.getProperty("scintx.contract.dir", "tests/fixtures/m2"));
    static final String ID = "submission-" + "1".repeat(32);
    static final String PURL = "pkg:npm/lodash@4.17.20";
    static final WaitOptions WAIT = new WaitOptions(Duration.ofSeconds(4), Duration.ofMillis(1));
    HttpServer server;
    ScintxClient client;
    final List<String> calls = Collections.synchronizedList(new ArrayList<>());

    static JsonNode load(String name) throws Exception {
        return ScintxClient.jsonMapper().readTree(VECTORS.resolve(name).toFile());
    }

    static String policyRequest(JsonNode terminal) {
        return "GET /proxy/v1/submissions/" + terminal.required("id").asText() + "/policy-report";
    }

    static ObjectNode snapshot(String status) {
        var s = ScintxClient.jsonMapper().createObjectNode().put("schemaVersion", "1").put("id", ID)
                .put("status", status).put("acceptedAt", "2026-11-30T00:00:00Z");
        s.putObject("artifact").put("purl", PURL);
        switch (status) {
            case "completed" -> s.put("reason", "all_providers_completed");
            case "partial" -> s.put("reason", "partial_provider_failure");
            case "failed" -> s.put("reason", "all_providers_failed").put("error", "Unavailable");
        }
        if (s.has("reason")) {
            s.put("completedAt", "2026-11-30T00:00:01Z");
        }
        s.put("futureField", 42);
        return s;
    }

    interface Handler {
        void serve(HttpExchange e) throws Exception;
    }

    void start(Handler handler) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", e -> {
            calls.add(e.getRequestMethod() + " " + e.getRequestURI().getRawPath());
            try {
                handler.serve(e);
            } catch (Exception ex) {
                reply(e, 500, ScintxClient.jsonMapper().createObjectNode().put("title",
                        ex.getClass().getName()));
            } finally {
                e.close();
            }
        });
        server.start();
        client = newClient();
    }

    PurlArtifact startUnusableReceipts() throws Exception {
        var behavior = load("sdk-behavior.json");
        var receipt = load(behavior.at("/polling-resume/receipt").asText());
        String id = receipt.required("id").asText();
        String location = "/v1/submissions/" + id;
        start(e -> {
            e.getRequestBody().readAllBytes();
            if (calls.size() == 1) {
                e.getResponseHeaders().set("Location", location);
                e.getResponseHeaders().set("Content-Type", "application/json");
                e.sendResponseHeaders(202, 1);
                e.getResponseBody().write('{');
            } else if (calls.size() == 2) {
                e.getResponseHeaders().set("Location", location);
                reply(e, 202, ScintxClient.jsonMapper().createObjectNode().put("id", id));
            } else if (calls.size() == 3) {
                e.getResponseHeaders().set("Location", location);
                reply(e, 201, receipt);
            } else {
                e.getResponseHeaders().set("Location",
                        behavior.at("/submission-location-conflict/location").asText());
                reply(e, 201, receipt);
            }
        });
        return new PurlArtifact(behavior.required("artifact").required("purl").asText());
    }

    String startSlowUpload(java.util.concurrent.CountDownLatch release) throws Exception {
        start(e -> {
            e.getRequestBody().readAllBytes();
            boolean post = e.getRequestMethod().equals("POST");
            if (post) {
                Thread.sleep(650);
            } else {
                release.await(3, java.util.concurrent.TimeUnit.SECONDS);
            }
            reply(e, post ? 202 : 200, snapshot(post ? "accepted" : "completed"));
        });
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/proxy";
    }

    ScintxClient newClient() {
        return new ScintxClient(
                Config.builder("http://127.0.0.1:" + server.getAddress().getPort() + "/proxy")
                        .token("local-token").timeout(Duration.ofSeconds(3)).maxRetries(2)
                        .allowInsecureHttp(true).build());
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
        Thread.interrupted();
    }

    static void reply(HttpExchange e, int status, JsonNode value) throws IOException {
        byte[] b = ScintxClient.jsonMapper().writeValueAsBytes(value);
        e.getResponseHeaders().set("Content-Type", "application/json");
        e.sendResponseHeaders(status, b.length);
        e.getResponseBody().write(b);
    }
}
