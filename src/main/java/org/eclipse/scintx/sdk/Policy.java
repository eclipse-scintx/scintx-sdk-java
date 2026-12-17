// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.GatewayJson.items;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Objects;

/** Policy identity, rule matches and the gateway's stored evaluation. */
public final class Policy {
    private Policy() {
    }

    /**
     * The policy outcome. UNKNOWN keeps an unfamiliar value in the report's wire.
     */
    public enum PolicyVerdict {
        SATISFIED("satisfied"), VIOLATED("violated"), UNDETERMINED("undetermined"), UNKNOWN(null);

        private final String wire;

        PolicyVerdict(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static PolicyVerdict fromWire(String value) {
            for (var v : values()) {
                if (v.wire != null && v.wire.equals(value)) {
                    return v;
                }
            }
            return UNKNOWN;
        }
    }

    /**
     * How much provider evidence the evaluation had. UNAVAILABLE means no check was
     * evaluated, so the verdict does not rest on scan results.
     */
    public enum EvidenceStatus {
        COMPLETE("complete"), PARTIAL("partial"), UNAVAILABLE("unavailable"), UNKNOWN(null);

        private final String wire;

        EvidenceStatus(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static EvidenceStatus fromWire(String value) {
            for (var v : values()) {
                if (v.wire != null && v.wire.equals(value)) {
                    return v;
                }
            }
            return UNKNOWN;
        }
    }

    /** Whether the gateway finished evaluating the policy. */
    public enum EvaluationStatus {
        COMPLETED("completed"), FAILED("failed"), UNKNOWN(null);

        private final String wire;

        EvaluationStatus(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static EvaluationStatus fromWire(String value) {
            for (var v : values()) {
                if (v.wire != null && v.wire.equals(value)) {
                    return v;
                }
            }
            return UNKNOWN;
        }
    }

    /** What a rule match cites: a finding, a provider run or a provider. */
    public enum RuleEvidenceType {
        FINDING("finding"), PROVIDER_RUN("providerRun"), PROVIDER("provider"), UNKNOWN(null);

        private final String wire;

        RuleEvidenceType(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static RuleEvidenceType fromWire(String value) {
            for (var v : values()) {
                if (v.wire != null && v.wire.equals(value)) {
                    return v;
                }
            }
            return UNKNOWN;
        }
    }

    /** The policy ID and version pinned on the submission. */
    public record PolicyRef(String id, String version) {
    }

    /**
     * One provider finding, run or provider that a rule match cites. Fields the
     * gateway omits are null.
     */
    public record RuleEvidence(RuleEvidenceType type, String provider, String capability,
            String check, String providerRunId, String providerReportId, String findingId,
            String status, String errorCode, JsonNode wire) {
        public RuleEvidence {
            wire = wire.deepCopy();
        }

        @Override
        public JsonNode wire() {
            return wire.deepCopy();
        }
    }

    public record RuleMatch(Artifact artifact, List<String> dependencyPath,
            List<RuleEvidence> evidence) {
        public RuleMatch {
            dependencyPath = List.copyOf(dependencyPath);
            evidence = List.copyOf(evidence);
        }
    }

    /**
     * A violation or annotation rule from the policy, such as {@code known-malware}
     * or {@code needs-review}, with what triggered it.
     */
    public record TriggeredRule(String id, String description, List<RuleMatch> matches) {
        public TriggeredRule {
            matches = List.copyOf(matches);
        }
    }

    /**
     * The gateway's stored policy evaluation of one terminal submission. The
     * gateway does not choose a registry action: map the verdict, evidence status
     * and rule IDs to your own procedure. {@code aggregateReportId} is null when
     * absent.
     */
    public static final class PolicyReport {
        private final JsonNode wire;

        private PolicyReport(JsonNode wire) {
            this.wire = wire;
        }

        public String id() {
            return wire.path("id").textValue();
        }

        public String submissionId() {
            return wire.path("submissionId").textValue();
        }

        public String aggregateReportId() {
            return wire.path("aggregateReportId").textValue();
        }

        public PolicyRef policy() {
            return reference(wire.path("policy"));
        }

        public Artifact artifact() {
            return new Artifact(wire.path("artifact"));
        }

        public EvaluationStatus evaluationStatus() {
            return EvaluationStatus.fromWire(wire.path("evaluationStatus").textValue());
        }

        public EvidenceStatus evidenceStatus() {
            return EvidenceStatus.fromWire(wire.path("evidenceStatus").textValue());
        }

        public PolicyVerdict policyVerdict() {
            return PolicyVerdict.fromWire(wire.path("policyVerdict").textValue());
        }

        public List<String> unresolvedRules() {
            return items(wire.path("unresolvedRules"), JsonNode::textValue);
        }

        public List<TriggeredRule> violations() {
            return items(wire.path("violations"), Policy::rule);
        }

        public List<TriggeredRule> annotations() {
            return items(wire.path("annotations"), Policy::rule);
        }

        /** All typed accessors read this observation's own JSON tree. */
        public JsonNode wire() {
            return wire;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof PolicyReport report && wire.equals(report.wire);
        }

        @Override
        public int hashCode() {
            return wire.hashCode();
        }

        /** Validate a saved policy report for the given submission. */
        public static PolicyReport parse(JsonNode saved, String submissionId)
                throws ProtocolException {
            var model = new GeneratedModels.PolicyReport(GatewayJson.savedCopy(saved));
            return PolicyValidation.checkReport(model, submissionId);
        }

        public String schemaVersion() {
            return wire.path("schemaVersion").textValue();
        }

        public boolean hasViolation(String ruleId) {
            return violations().stream().anyMatch(rule -> Objects.equals(rule.id(), ruleId));
        }

        public boolean hasAnnotation(String ruleId) {
            return annotations().stream().anyMatch(rule -> Objects.equals(rule.id(), ruleId));
        }
    }

    static PolicyRef reference(JsonNode policy) {
        return new PolicyRef(policy.path("id").textValue(), policy.path("version").textValue());
    }

    static PolicyReport report(JsonNode node) {
        return new PolicyReport(node);
    }

    private static TriggeredRule rule(JsonNode node) {
        return new TriggeredRule(node.path("id").textValue(), node.path("description").textValue(),
                items(node.path("matches"), Policy::match));
    }

    private static RuleMatch match(JsonNode node) {
        return new RuleMatch(new Artifact(node.path("artifact")),
                items(node.path("dependencyPath"), JsonNode::textValue),
                items(node.path("evidence"), Policy::evidence));
    }

    private static RuleEvidence evidence(JsonNode node) {
        return new RuleEvidence(RuleEvidenceType.fromWire(node.path("type").textValue()),
                node.path("provider").textValue(), node.path("capability").textValue(),
                node.path("check").textValue(), node.path("providerRunId").textValue(),
                node.path("providerReportId").textValue(), node.path("findingId").textValue(),
                node.path("status").textValue(), node.path("errorCode").textValue(), node);
    }
}
