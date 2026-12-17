// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.GatewayJson.items;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.eclipse.scintx.sdk.Evidence.AttributedCheck;
import org.eclipse.scintx.sdk.Evidence.AttributedFinding;
import org.eclipse.scintx.sdk.Evidence.Severity;
import org.eclipse.scintx.sdk.Policy.EvidenceStatus;
import org.eclipse.scintx.sdk.Policy.PolicyRef;
import org.eclipse.scintx.sdk.Policy.PolicyReport;
import org.eclipse.scintx.sdk.Policy.PolicyVerdict;
import org.eclipse.scintx.sdk.Reports.AggregateReport;
import org.eclipse.scintx.sdk.Reports.ProviderReport;
import org.eclipse.scintx.sdk.Reports.ProviderSummary;

/**
 * A gateway snapshot retaining the entire wire document, including unknown
 * fields.
 */
public final class Submission {
    private final JsonNode wire;

    Submission(JsonNode wire) {
        this.wire = wire;
    }

    /**
     * This observation's JSON tree. Edits cannot change subsequent SDK decisions.
     */
    public JsonNode wire() {
        return wire;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Submission submission && wire.equals(submission.wire);
    }

    @Override
    public int hashCode() {
        return wire.hashCode();
    }

    /** Submission lifecycle. Terminal states are completed, partial and failed. */
    public enum SubmissionStatus {
        ACCEPTED("accepted", false), RUNNING("running", false), COMPLETED("completed",
                true), PARTIAL("partial", true), FAILED("failed", true),
        /**
         * A value this SDK version does not know. Read {@link Submission#statusText()}.
         */
        UNKNOWN(null, false);

        private final String wire;
        private final boolean terminal;

        SubmissionStatus(String wire, boolean terminal) {
            this.wire = wire;
            this.terminal = terminal;
        }

        public String wireValue() {
            return wire;
        }

        public boolean isTerminal() {
            return terminal;
        }

        public static SubmissionStatus fromWire(String value) {
            for (var status : values()) {
                if (status.wire != null && status.wire.equals(value)) {
                    return status;
                }
            }
            return UNKNOWN;
        }
    }

    /**
     * Validate a saved gateway snapshot with the same rules used for HTTP
     * responses.
     */
    public static Submission parse(JsonNode saved) throws ProtocolException {
        var model = new GeneratedModels.Submission(GatewayJson.savedCopy(saved));
        return SubmissionValidation.snapshot(model, null);
    }

    public String schemaVersion() {
        return wire.path("schemaVersion").textValue();
    }

    public String id() {
        return wire.path("id").asText();
    }

    /**
     * The lifecycle state. An unfamiliar wire value is
     * {@link SubmissionStatus#UNKNOWN}.
     */
    public SubmissionStatus status() {
        return SubmissionStatus.fromWire(statusText());
    }

    /** The status exactly as the gateway spelled it. */
    public String statusText() {
        return wire.path("status").asText();
    }

    public boolean isTerminal() {
        return status().isTerminal();
    }

    /** Raw terminal reason, including values added by a later gateway. */
    public String reason() {
        return wire.path("reason").textValue();
    }

    public Optional<PolicyRef> policy() {
        var policy = wire.path("policy");
        return policy.isObject() ? Optional.of(Policy.reference(policy)) : Optional.empty();
    }

    public Optional<ProviderSummary> providerSummary() {
        return Reports.providerSummary(wire.path("providerSummary"));
    }

    public Optional<PolicyVerdict> policyVerdict() {
        return Optional.ofNullable(wire.path("policyVerdict").textValue())
                .map(PolicyVerdict::fromWire);
    }

    public Optional<EvidenceStatus> evidenceStatus() {
        return Optional.ofNullable(wire.path("evidenceStatus").textValue())
                .map(EvidenceStatus::fromWire);
    }

    /**
     * When the gateway accepted the submission. The client validates it on read.
     */
    public Instant acceptedAt() {
        return OffsetDateTime.parse(wire.path("acceptedAt").asText()).toInstant();
    }

    public Artifact artifact() {
        return new Artifact(wire.path("artifact"));
    }

    /**
     * @throws ArithmeticException
     *             if the wire count exceeds the signed integer range
     */
    public Integer attempts() {
        return wire.path("attempts").isIntegralNumber()
                ? wire.get("attempts").bigIntegerValue().intValueExact()
                : null;
    }

    /**
     * @throws ArithmeticException
     *             if the wire count exceeds the signed integer range
     */
    public Integer interruptions() {
        return wire.path("interruptions").isIntegralNumber()
                ? wire.get("interruptions").bigIntegerValue().intValueExact()
                : null;
    }

    /** Present once the submission is terminal. */
    public Optional<Instant> completedAt() {
        var value = wire.path("completedAt").textValue();
        return value == null
                ? Optional.empty()
                : Optional.of(OffsetDateTime.parse(value).toInstant());
    }

    public List<ProviderReport> reports() {
        return items(wire.path("reports"), ProviderReport::new);
    }

    /** Return every run from this provider, in gateway order. */
    public List<ProviderReport> reportsFor(String provider) {
        return Evidence.reportsFor(this, provider);
    }

    /** The aggregate report embedded in this snapshot, without another request. */
    public Optional<AggregateReport> aggregateReport() {
        var report = wire.path("aggregateReport");
        return report.isObject() ? Optional.of(new AggregateReport(report)) : Optional.empty();
    }

    /** The stored policy report a terminal submission embeds. */
    public Optional<PolicyReport> policyReport() {
        var report = wire.path("policyReport");
        return report.isObject() ? Optional.of(Policy.report(report)) : Optional.empty();
    }

    public String error() {
        return wire.path("error").textValue();
    }

    /**
     * Includes unevaluated checks and retains their original provider run and
     * capability.
     */
    public List<AttributedCheck> checks() {
        return Evidence.checks(this);
    }

    /**
     * Observed findings from evaluated checks, retaining duplicates and source
     * attribution.
     */
    public List<AttributedFinding> findings() {
        return Evidence.findings(this);
    }

    /**
     * Whether any run of the named check was evaluated, including one from partial
     * coverage.
     */
    public boolean hasEvaluatedCheck(String provider, String capability, String name) {
        return Evidence.hasEvaluatedCheck(this, provider, capability, name);
    }

    /**
     * Complete coverage of reported work. Applications can additionally require
     * specific checks.
     */
    public boolean hasCompleteCoverage() {
        return Evidence.hasCompleteCoverage(this);
    }

    /** Whether any evaluated finding is at or above the threshold. */
    public boolean hasFindingAtLeast(Severity threshold) {
        return Evidence.hasFindingAtLeast(this, threshold);
    }

    /** The most severe recognised severity among evaluated findings. */
    public Optional<Severity> highestSeverity() {
        return Evidence.highestSeverity(this);
    }
}
