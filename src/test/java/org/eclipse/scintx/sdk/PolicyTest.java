// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Policy.EvidenceStatus;
import static org.eclipse.scintx.sdk.Policy.PolicyReport;
import static org.eclipse.scintx.sdk.Policy.PolicyVerdict;
import static org.eclipse.scintx.sdk.Policy.RuleEvidenceType;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PolicyTest extends ClientTestSupport {
    @Test
    void pendingPolicyRetryDefault() throws Exception {
        var behavior = load("sdk-behavior.json");
        var scenario = behavior.required("pending-policy-retry-default");
        var terminal = load(behavior.required("terminal").asText());
        start(e -> reply(e, scenario.required("status").asInt(),
                ScintxClient.jsonMapper().createObjectNode().put("title", "report_not_ready")));
        var handle = client.submissions().get(terminal.required("id").asText());
        var error = assertThrows(PolicyReportPendingException.class, handle::fetchPolicyReport);
        assertEquals(scenario.required("retryAfterMs").asLong(), error.retryAfter.toMillis());
        assertEquals(List.of(policyRequest(terminal)), calls);
    }

    @Test
    void policyReportNotReady() throws Exception {
        var problem = load("cases/policy-report-not-ready.problem.json");
        assertEquals(409, problem.required("status").asInt());
        var retryAfter = new AtomicReference<String>();
        start(e -> {
            if (retryAfter.get() != null) {
                e.getResponseHeaders().set("Retry-After", retryAfter.get());
            }
            reply(e, 409, problem);
        });
        String id = "submission-" + "0123456789abcdef".repeat(2);
        var handle = client.submissions().get(id);
        var pending = assertThrows(PolicyReportPendingException.class, handle::fetchPolicyReport);
        assertEquals(id, pending.submissionId);
        assertEquals(Duration.ofSeconds(1), pending.retryAfter);
        assertEquals("report_not_ready",
                ((HttpStatusException) pending.getCause()).problem.path("title").textValue());
        assertEquals(List.of("GET /proxy/v1/submissions/" + id + "/policy-report"), calls);
        retryAfter.set("3");
        assertEquals(Duration.ofSeconds(3), assertThrows(PolicyReportPendingException.class,
                handle::fetchPolicyReport).retryAfter);
    }

    @Test
    void policyReportNotFound() throws Exception {
        var body = new AtomicReference<>(load("cases/policy-report-not-found.problem.json"));
        var status = new AtomicInteger(body.get().required("status").asInt());
        start(e -> reply(e, status.get(), body.get()));
        String id = "submission-" + "0123456789abcdef".repeat(2);
        var handle = client.submissions().get(id);
        var missing = assertThrows(HttpStatusException.class, handle::fetchPolicyReport);
        assertEquals(404, missing.status);
        assertEquals("not_found", missing.problem.path("title").textValue());

        status.set(200);
        body.set(load("cases/02-clean-package.policy-report.json"));
        assertThrows(ProtocolException.class, handle::fetchPolicyReport);
    }

    @Test
    void cleanResultIsDistinctFromMissingEvidence() throws Exception {
        var clean = savedReport("02-clean-package");
        assertEquals(PolicyVerdict.SATISFIED, clean.policyVerdict());
        assertEquals(EvidenceStatus.COMPLETE, clean.evidenceStatus());
        assertTrue(clean.unresolvedRules().isEmpty() && clean.violations().isEmpty());
        for (String name : List.of("09-digest-sha256", "11-content-upload")) {
            var unscanned = savedReport(name);
            assertEquals(PolicyVerdict.UNDETERMINED, unscanned.policyVerdict(), name);
            assertEquals(EvidenceStatus.UNAVAILABLE, unscanned.evidenceStatus(), name);
            assertFalse(unscanned.unresolvedRules().isEmpty(), name);
        }
        var failed = savedReport("63-both-500-failed");
        assertEquals(PolicyVerdict.VIOLATED, failed.policyVerdict());
        assertEquals(EvidenceStatus.UNAVAILABLE, failed.evidenceStatus());
        assertTrue(failed.hasViolation("provider-run-incomplete"));
        assertFalse(failed.unresolvedRules().isEmpty());
    }

    @Test
    void policyReportKeepsUnfamiliarValuesAndRequiresKnownFields() throws Exception {
        var body = new AtomicReference<JsonNode>();
        start(e -> reply(e, 200, body.get()));
        var lodash = load("cases/01-readme-lodash.policy-report.json");
        var handle = client.submissions().get(lodash.path("submissionId").asText());
        body.set(((ObjectNode) lodash.deepCopy()).put("policyVerdict", "waived")
                .put("evidenceStatus", "sparse").put("extra", 1));
        var report = handle.fetchPolicyReport();
        assertEquals(PolicyVerdict.UNKNOWN, report.policyVerdict());
        assertEquals(EvidenceStatus.UNKNOWN, report.evidenceStatus());
        assertEquals("waived", report.wire().path("policyVerdict").textValue());
        assertEquals(1, report.wire().path("extra").asInt());
        body.set(((ObjectNode) lodash.deepCopy()).without("annotations"));
        assertThrows(ProtocolException.class, handle::fetchPolicyReport);
    }

    @Test
    void policyEvidenceStatusMatchesTheOtherSdks() throws Exception {
        var report = savedReport("50-oss-401-partial");
        var evidence = report.violations().stream().flatMap(v -> v.matches().stream())
                .flatMap(m -> m.evidence().stream()).toList();
        assertFalse(evidence.isEmpty());
        for (var ref : evidence) {
            assertEquals(RuleEvidenceType.PROVIDER_RUN, ref.type());
            assertEquals(ref.wire().path("status").textValue(), ref.status());
            assertNotEquals(null, ref.errorCode());
            assertNull(ref.capability());
            assertNull(ref.findingId());
        }
    }

    private static PolicyReport savedReport(String name) throws Exception {
        var raw = load("cases/" + name + ".policy-report.json");
        return PolicyReport.parse(raw, raw.path("submissionId").asText());
    }
}
