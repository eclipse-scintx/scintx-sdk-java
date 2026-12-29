// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import static org.eclipse.scintx.sdk.Evidence.Severity;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class EvidenceTest extends ClientTestSupport {
    @Test
    void aggregateReport() throws Exception {
        var behavior = load("sdk-behavior.json");
        var terminal = (ObjectNode) load(behavior.required("terminal").asText());
        var expected = (ObjectNode) terminal.required("aggregateReport");
        String id = terminal.required("id").asText();
        var body = new AtomicReference<JsonNode>(expected);
        var status = new AtomicInteger(200);
        start(e -> reply(e, status.get(), body.get()));
        var handle = client.submissions().get(id);
        var embedded = Submission.parse(terminal).aggregateReport().orElseThrow();
        var receipt = load(behavior.at("/polling-resume/receipt").asText());
        assertTrue(Submission.parse(receipt).aggregateReport().isEmpty());
        assertTrue(calls.isEmpty());

        var report = handle.fetchAggregateReport();
        String request = "GET /proxy/v1/submissions/" + id + "/aggregate-report";
        assertEquals(List.of(request), calls);
        assertEquals(expected, report.wire());
        assertEquals(embedded, report);
        assertEquals(report, Reports.AggregateReport.parse(expected, id));
        assertEquals("1", report.schemaVersion());
        assertEquals(expected.required("gateway"), report.gateway());
        assertEquals(expected.required("policy"), report.policy());
        assertEquals(expected.required("submission"), report.submission());
        assertEquals(expected.required("artifact"), report.artifact().wire());
        assertEquals(expected.required("id").asText(), report.id());
        assertEquals(id, report.submissionId());
        assertEquals(expected.required("providers"),
                ScintxClient.jsonMapper().valueToTree(report.providers()));
        assertEquals(expected.required("providerRuns"),
                ScintxClient.jsonMapper().valueToTree(report.providerRuns()));
        assertEquals(expected.required("providerReports"), ScintxClient.jsonMapper().valueToTree(
                report.providerReports().stream().map(Reports.ProviderReport::wire).toList()));

        var missing = expected.deepCopy();
        missing.remove("providerRuns");
        var unrelated = expected.deepCopy();
        ((ObjectNode) unrelated.required("submission")).put("id", ID);
        for (var invalid : List.of(missing, unrelated, expected.deepCopy().put("id", " "))) {
            body.set(invalid);
            assertThrows(ProtocolException.class, () -> Reports.AggregateReport.parse(invalid, id));
            assertThrows(ProtocolException.class, handle::fetchAggregateReport);
            var bad = terminal.deepCopy();
            bad.set("aggregateReport", invalid);
            assertThrows(ProtocolException.class, () -> Submission.parse(bad));
        }
        var conflicting = terminal.deepCopy();
        ((ObjectNode) conflicting.required("policyReport")).put("aggregateReportId", "other");
        assertThrows(ProtocolException.class, () -> Submission.parse(conflicting));

        for (String outcome : List.of("not-found", "not-ready")) {
            var problem = (ObjectNode) load("cases/policy-report-" + outcome + ".problem.json");
            if ("not-ready".equals(outcome)) {
                problem.put("detail", "aggregate report is not ready yet");
            }
            status.set("not-ready".equals(outcome) ? 409 : 404);
            assertEquals(status.get(), problem.required("status").asInt());
            body.set(problem);
            var error = assertThrows(HttpStatusException.class, handle::fetchAggregateReport);
            assertEquals(status.get(), error.status);
            assertEquals(problem, error.problem);
        }
        assertEquals(Collections.nCopies(6, request), calls);
    }

    @Test
    void embeddedPolicyMismatch() throws Exception {
        var terminal = load("cases/02-clean-package.terminal.json");
        var mismatches = Map.of("submissionId", "submission-" + "b".repeat(32), "policyVerdict",
                "violated", "evidenceStatus", "unavailable");
        for (var entry : mismatches.entrySet()) {
            var snapshot = terminal.deepCopy();
            ((ObjectNode) snapshot.required("policyReport")).put(entry.getKey(), entry.getValue());
            assertThrows(ProtocolException.class, () -> Submission.parse(snapshot), entry.getKey());
        }

        var expected = (ObjectNode) terminal.required("policyReport");
        expected.putObject("extension").putArray("nested").add(true);
        var numeric = expected.deepCopy();
        numeric.putObject("extension").putArray("nested").add(1);
        var body = new AtomicReference<>(expected);
        start(e -> {
            boolean post = e.getRequestMethod().equals("POST");
            reply(e, post ? 202 : 200, post ? terminal : body.get());
        });
        var handle = client.submissions()
                .create(new PurlArtifact(terminal.at("/artifact/purl").asText()));
        var exposed = (ObjectNode) handle.acceptedSnapshot().wire();
        exposed.put("policyVerdict", "violated");
        ((ObjectNode) exposed.required("policyReport")).put("id", "other");
        for (var conflict : List.of(expected.deepCopy().put("policyVerdict", "violated"),
                expected.deepCopy().put("id", "other"), numeric)) {
            body.set(conflict);
            var error = assertThrows(ProtocolException.class, handle::fetchPolicyReport);
            assertEquals(terminal.required("id").asText(), error.submissionId);
            assertEquals(terminal, error.submission.wire());
        }
        body.set(expected);
        assertEquals(expected, handle.fetchPolicyReport().wire());
        String get = policyRequest(terminal);
        assertEquals(List.of("POST /proxy/v1/submissions", get, get, get, get), calls);
    }

    @Test
    void nestedReportFieldTypes() throws Exception {
        var evidence = load("cases/01-readme-lodash.terminal.json");
        var report = (ObjectNode) evidence.at("/reports/0");
        var check = (ObjectNode) report
                .at("/capabilities/vulnerabilities/checks/known-vulnerabilities");
        for (String status : List.of("not_evaluated", "errored", "future", "evaluated")) {
            check.put("status", status);
            var parsed = Submission.parse(evidence);
            assertEquals(evidence, parsed.wire());
            var source = parsed.checks().stream()
                    .filter(item -> "osv".equals(item.report().provider())
                            && "known-vulnerabilities".equals(item.name()))
                    .findFirst().orElseThrow();
            assertEquals("GHSA-mock-0001", source.findings().get(0).id());
            assertEquals("evaluated".equals(status), parsed.findings().stream()
                    .anyMatch(item -> "GHSA-mock-0001".equals(item.finding().id())));
        }
        assertEquals(report.required("id").asText(),
                Submission.parse(evidence).reports().get(0).id());
        report.remove("id");
        assertThrows(ProtocolException.class, () -> Submission.parse(evidence));
        var terminal = load(load("sdk-behavior.json").required("terminal").asText());
        var aggregate = terminal.required("aggregateReport");
        var run = (ObjectNode) aggregate.at("/providerRuns/0");
        run.putNull("completedAt").putNull("reportId");
        assertEquals(aggregate, Submission.parse(terminal).aggregateReport().orElseThrow().wire());
        run.remove("reportId");
        assertThrows(ProtocolException.class, () -> Submission.parse(terminal));
        run.putNull("reportId").put("durationMs", true);
        assertThrows(ProtocolException.class, () -> Submission.parse(terminal));
        run.put("durationMs", 1);
        ((ObjectNode) aggregate.at("/providerReports/0")).put("schemaVersion", "2");
        assertThrows(ProtocolException.class, () -> Submission.parse(terminal));
    }

    @Test
    void optionalProviderVerdict() throws Exception {
        var terminal = load(load("sdk-behavior.json").required("terminal").asText());
        var report = (ObjectNode) terminal.at("/reports/0");
        report.remove("providerVerdict");
        var omitted = Submission.parse(terminal).reports().get(0);
        assertNull(omitted.providerVerdict());
        assertFalse(omitted.wire().has("providerVerdict"));
        report.putNull("providerVerdict");
        var explicit = Submission.parse(terminal).reports().get(0);
        assertNull(explicit.providerVerdict());
        assertTrue(explicit.wire().required("providerVerdict").isNull());
        report.put("providerVerdict", "new-verdict");
        assertEquals("new-verdict", Submission.parse(terminal).reports().get(0).providerVerdict());
        report.put("providerVerdict", 2);
        assertThrows(ProtocolException.class, () -> Submission.parse(terminal));
    }

    @Test
    void nestedProviderDetails() throws Exception {
        var terminal = load("cases/01-readme-lodash.terminal.json");
        for (String key : List.of("id", "title")) {
            var broken = terminal.deepCopy();
            ((ObjectNode) broken.at("/reports/0/capabilities/threats/checks/malware/findings/0"))
                    .put(key, "");
            assertThrows(ProtocolException.class, () -> Submission.parse(broken));
        }
        var aggregate = terminal.required("aggregateReport");
        ((ObjectNode) aggregate.at("/providerReports/0")).put("providerRunId", "");
        assertThrows(ProtocolException.class, () -> Submission.parse(terminal));
        start(e -> reply(e, 200, aggregate));
        var handle = client.submissions().get(terminal.required("id").asText());
        assertThrows(ProtocolException.class, handle::fetchAggregateReport);
        var failed = load("cases/63-both-500-failed.terminal.json");
        ((ObjectNode) failed.at("/reports/0/capabilities/threats/checks/malware/error"))
                .put("message", "");
        assertThrows(ProtocolException.class, () -> Submission.parse(failed));
    }

    @Test
    void generatedModelChecksAndFutureEvidence() throws Exception {
        var s = snapshot("completed");
        var r = s.putArray("reports").addObject().put("schemaVersion", "1").put("id", "report-run")
                .put("providerRunId", "run").put("adapterVersion", "1")
                .put("provider", "new-provider").put("providerVerdict", "new-verdict");
        var c = r.putObject("capabilities").putObject("new-capability").put("status", "future")
                .putObject("checks").putObject("new-check");
        c.put("status", "new-status").putArray("findings").addObject().put("id", "finding")
                .put("type", "new-type").put("severity", "new-score").put("title", "New finding");
        start(e -> reply(e, 200, s));
        var h = client.submissions().get(ID);
        var report = h.fetch().reports().get(0);
        assertEquals("new-verdict", report.providerVerdict());
        assertEquals("new-score", report.capabilities().get("new-capability").checks()
                .get("new-check").findings().get(0).severity());
        r.putNull("providerVerdict");
        assertNull(h.fetch().reports().get(0).providerVerdict());
        // schema/provider-report.schema.json allows both null and omission.
        r.remove("providerVerdict");
        var omitted = h.fetch().reports().get(0);
        assertNull(omitted.providerVerdict());
        assertFalse(omitted.wire().has("providerVerdict"));
        r.put("providerVerdict", 2);
        assertThrows(ProtocolException.class, h::fetch);
    }

    @Test
    void evidenceQueriesRetainAttributionAndDoNotFetchAgain() throws Exception {
        var wire = (ObjectNode) load("cases/01-readme-lodash.terminal.json");
        var runs = wire.withArray("reports");
        var duplicate = (ObjectNode) runs.get(0).deepCopy();
        duplicate.put("providerRunId", "second-osv-run");
        ((ObjectNode) duplicate.at("/capabilities/threats/checks/malware/findings/0"))
                .put("severity", "future-level").put("futureField", "kept");
        ((ObjectNode) duplicate.at("/capabilities/vulnerabilities/checks/known-vulnerabilities"))
                .put("status", "future-check");
        runs.add(duplicate);
        start(e -> reply(e, 200, wire));
        var scan = client.submissions().get(wire.path("id").asText()).fetch();
        assertTrue(scan.isTerminal());
        assertFalse(scan.hasCompleteCoverage());
        assertEquals(2, scan.reportsFor("osv").size());
        assertTrue(scan.reportsFor("absent").isEmpty());
        assertEquals(5, scan.checks().size());
        assertEquals(4, scan.findings().size());
        var second = scan.findings().get(3);
        assertEquals("osv", second.check().provider());
        assertEquals("second-osv-run", second.check().providerRunId());
        assertEquals("threats", second.check().capability());
        assertEquals(Reports.CapabilityStatus.COMPLETED, second.check().capabilityStatus());
        assertEquals("malware", second.check().name());
        assertEquals(Reports.CheckStatus.EVALUATED, second.check().status());
        assertTrue(second.check().isEvaluated());
        assertTrue(second.check().error().isEmpty());
        assertEquals(List.of(second.finding()), second.check().findings());
        assertEquals("MAL-2099-0002", second.finding().id());
        assertEquals(List.of("MAL-2099-0002"), second.finding().identifiers());
        assertEquals(scan.artifact(), second.finding().artifact().orElseThrow());
        assertEquals("future-level", second.finding().severity());
        assertTrue(second.finding().severityLevel().isEmpty());
        assertFalse(second.finding().hasKnownSeverity());
        assertTrue(scan.findings().get(0).finding().hasKnownSeverity());
        assertFalse(second.finding().severityAtLeast(Severity.INFO));
        assertEquals("kept", second.finding().wire().path("futureField").textValue());
        // Unfamiliar levels and unevaluated checks do not count towards the maximum.
        assertEquals(Severity.CRITICAL, scan.highestSeverity().orElseThrow());
        assertTrue(scan.hasEvaluatedCheck("osv", "threats", "malware"));
        assertTrue(scan.findings().get(0).finding().severityAtLeast(Severity.MEDIUM));
        assertEquals(List.of("GET /proxy/v1/submissions/" + scan.id()), calls);
    }

    @Test
    void coverageDistinguishesAbsentIncompleteAndEvaluatedClean() throws Exception {
        var receipt = new Submission(load("cases/02-clean-package.receipt.json"));
        assertFalse(receipt.isTerminal());
        assertFalse(receipt.hasCompleteCoverage());
        var clean = (ObjectNode) load("cases/02-clean-package.terminal.json");
        var full = new Submission(clean);
        assertTrue(full.hasCompleteCoverage());
        assertTrue(full.findings().isEmpty());
        assertTrue(full.highestSeverity().isEmpty());
        assertFalse(full.hasEvaluatedCheck("unknown-provider", "new-capability", "new-check"));

        var partial = (ObjectNode) load("cases/50-oss-401-partial.terminal.json");
        ((ObjectNode) partial.at("/reports/0/capabilities/threats")).put("status", "partial");
        var incomplete = new Submission(partial);
        assertTrue(incomplete.isTerminal());
        assertFalse(incomplete.hasCompleteCoverage());
        assertTrue(incomplete.hasEvaluatedCheck("osv", "threats", "malware"));
        assertFalse(incomplete.hasEvaluatedCheck("ossindex", "vulnerabilities",
                "known-vulnerabilities"));
        var error = incomplete.checks().stream().filter(c -> !c.isEvaluated()).findFirst()
                .orElseThrow().error().orElseThrow();
        assertEquals("authentication_failed", error.code());
        assertFalse(error.retryable());

        ((ObjectNode) clean.at("/reports/0/capabilities/threats/checks")).removeAll();
        assertFalse(new Submission(clean).hasCompleteCoverage());
        ((ObjectNode) clean.at("/reports/0/capabilities")).removeAll();
        assertFalse(new Submission(clean).hasCompleteCoverage());
        clean.remove("reports");
        assertFalse(new Submission(clean).hasCompleteCoverage());
        assertFalse(new Submission(snapshot("new-state")).isTerminal());
    }
}
