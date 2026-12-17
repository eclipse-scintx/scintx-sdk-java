// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.regex.Pattern;
import org.eclipse.scintx.sdk.Submission.SubmissionStatus;

/**
 * Shared semantic validation after structural decoding, including saved
 * submissions.
 */
final class SubmissionValidation {
    private static final Pattern GATEWAY_TIME = Pattern
            .compile("[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}"
                    + "(?:[.][0-9]{1,9})?(?:[Zz]|[+-][0-9]{2}:[0-9]{2})");

    private SubmissionValidation() {
    }

    private static void nonempty(String value, String name) throws ProtocolException {
        if (value.isBlank()) {
            throw new ProtocolException("Missing or invalid text field " + name);
        }
    }

    private static void timestamp(String value, String name) throws ProtocolException {
        if (value.startsWith("0000-") || !GATEWAY_TIME.matcher(value).matches()) {
            throw new ProtocolException("Invalid timestamp " + name);
        }
        try {
            OffsetDateTime.parse(value);
        } catch (DateTimeException e) {
            throw new ProtocolException("Invalid timestamp " + name);
        }
    }

    private static void nonnegative(BigInteger value, String name) throws ProtocolException {
        if (value != null && value.signum() < 0) {
            throw new ProtocolException("Negative " + name);
        }
    }

    private static void checkReport(GeneratedModels.ProviderReport report)
            throws ProtocolException {
        nonempty(report.id, "id");
        nonempty(report.providerRunId, "providerRunId");
        nonempty(report.provider, "provider");
        nonempty(report.adapterVersion, "adapterVersion");
        for (var capability : report.capabilities.values()) {
            nonempty(capability.status, "status");
            for (var check : capability.checks.values()) {
                nonempty(check.status, "status");
                for (var finding : check.findings) {
                    nonempty(finding.id, "id");
                    nonempty(finding.type, "type");
                    nonempty(finding.severity, "severity");
                    nonempty(finding.title, "title");
                    if (finding.artifact != null) {
                        Artifact.validate(finding.artifact);
                    }
                }
                if (check.error != null) {
                    nonempty(check.error.code, "code");
                    nonempty(check.error.message, "message");
                }
            }
        }
    }

    static void checkAggregateIdentity(GeneratedModels.AggregateReport report, String submissionId)
            throws ProtocolException {
        if (report.id.isBlank()) {
            throw new ProtocolException("Invalid aggregate report ID");
        }
        if (!submissionId.equals(report.submission.id)) {
            throw new ProtocolException("Aggregate report belongs to another submission");
        }
        Artifact.validate(report.artifact);
        var policy = report.policy;
        if (policy.evaluationDeadlineMs.signum() <= 0 || policy.capabilities.isEmpty()
                || policy.id.isBlank() || policy.version.isBlank()) {
            throw new ProtocolException("Invalid aggregate policy");
        }
        for (var run : report.providerRuns) {
            nonnegative(run.durationMs, "durationMs");
        }
        for (var provider : report.providerReports) {
            checkReport(provider);
        }
    }

    static boolean invalidId(String id) {
        return id == null || id.isBlank() || id.equals(".") || id.equals("..");
    }

    private static void checkTerminal(GeneratedModels.Submission n) throws ProtocolException {
        var status = SubmissionStatus.fromWire(n.status);
        if (status == SubmissionStatus.ACCEPTED || status == SubmissionStatus.RUNNING) {
            for (String name : List.of("reason", "completedAt", "providerSummary", "evidenceStatus",
                    "policyVerdict", "aggregateReport", "policyReport", "error")) {
                if (n.raw.has(name)) {
                    throw new ProtocolException("Active submission cannot include " + name);
                }
            }
        }
        if (!status.isTerminal()) {
            return;
        }
        if (n.completedAt == null || n.reason == null || n.reason.isBlank()) {
            throw new ProtocolException("Terminal submission requires completedAt and reason");
        }
        if (status == SubmissionStatus.FAILED
                ? n.error == null || n.error.isBlank()
                : n.error != null) {
            throw new ProtocolException("Only failed submissions must include an error");
        }
        // Keep future reasons readable, but reject contradictions we can identify.
        var expected = switch (n.reason) {
            case "all_providers_completed" -> SubmissionStatus.COMPLETED;
            case "partial_provider_failure" -> SubmissionStatus.PARTIAL;
            case "all_providers_failed", "unsupported_artifact", "no_providers_configured",
                    "execution_timeout", "max_attempts_exceeded", "internal_error" ->
                SubmissionStatus.FAILED;
            default -> status;
        };
        if (status != expected) {
            throw new ProtocolException("Submission reason contradicts terminal status");
        }
    }

    static Submission snapshot(GeneratedModels.Submission n, String expectedId)
            throws ProtocolException {
        String id = n.id;
        if (invalidId(id) || expectedId != null && !expectedId.equals(id)) {
            throw new ProtocolException("Submission ID does not match the request");
        }
        if (n.status.isBlank()) {
            throw new ProtocolException("Blank submission status");
        }
        timestamp(n.acceptedAt, "acceptedAt");
        if (n.completedAt != null) {
            timestamp(n.completedAt, "completedAt");
        }
        checkTerminal(n);
        if (n.policy != null && (n.policy.id.isBlank() || n.policy.version.isBlank())) {
            throw new ProtocolException("Invalid submission policy");
        }
        Artifact.validate(n.artifact);
        nonnegative(n.attempts, "attempts");
        nonnegative(n.interruptions, "interruptions");
        if (n.providerSummary != null) {
            var summary = n.providerSummary;
            nonnegative(summary.selected, "selected");
            nonnegative(summary.completed, "completed");
            nonnegative(summary.partial, "partial");
            nonnegative(summary.undetermined, "undetermined");
            nonnegative(summary.errored, "errored");
        }
        if (n.reports != null) {
            for (var report : n.reports) {
                checkReport(report);
            }
        }
        checkEmbeddedReports(n);
        return new Submission(n.raw);
    }

    private static void checkEmbeddedReports(GeneratedModels.Submission n)
            throws ProtocolException {
        var id = n.id;
        var policy = n.policyReport;
        if (n.aggregateReport != null) {
            checkAggregateIdentity(n.aggregateReport, id);
        }
        if (policy != null) {
            PolicyValidation.validate(policy, id);
            PolicyValidation.checkSummary(n.raw, policy.raw);
        }
    }
}
