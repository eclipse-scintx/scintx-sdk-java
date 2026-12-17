// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
// Generated from the SCINTX gateway OpenAPI document. Do not edit.
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;

final class GeneratedModels {
    private GeneratedModels() {
    }

    static final class AdapterError extends WireModel {
        final String code;
        final String message;
        final Boolean retryable;

        AdapterError(JsonNode raw) throws ProtocolException {
            super(raw);
            code = required("code", TEXT);
            message = required("message", TEXT);
            retryable = required("retryable", BOOLEAN);
        }
    }

    static final class AggregateReport extends WireModel {
        final String schemaVersion;
        final String id;
        final ReportSubmission submission;
        final Artifact artifact;
        final Gateway gateway;
        final ReportPolicy policy;
        final List<Provider> providers;
        final List<ProviderRun> providerRuns;
        final List<ProviderReport> providerReports;

        AggregateReport(JsonNode raw) throws ProtocolException {
            super(raw);
            schemaVersion = required("schemaVersion", TEXT);
            id = required("id", TEXT);
            submission = required("submission", ReportSubmission::new);
            artifact = required("artifact", Artifact::new);
            gateway = required("gateway", Gateway::new);
            policy = required("policy", ReportPolicy::new);
            providers = required("providers", array(Provider::new));
            providerRuns = required("providerRuns", array(ProviderRun::new));
            providerReports = required("providerReports", array(ProviderReport::new));
        }
    }

    static final class Artifact extends WireModel {
        final String purl;
        final String submittedPurl;
        final Digest digest;
        final ContentMeta contentMeta;

        Artifact(JsonNode raw) throws ProtocolException {
            super(raw);
            purl = optional("purl", TEXT);
            submittedPurl = optional("submittedPurl", TEXT);
            digest = optional("digest", Digest::new);
            contentMeta = optional("contentMeta", ContentMeta::new);
        }
    }

    static final class CapabilityReport extends WireModel {
        final String status;
        final Map<String, CheckReport> checks;

        CapabilityReport(JsonNode raw) throws ProtocolException {
            super(raw);
            status = required("status", TEXT);
            checks = required("checks", map(CheckReport::new));
        }
    }

    static final class CheckReport extends WireModel {
        final String status;
        final List<Finding> findings;
        final AdapterError error;

        CheckReport(JsonNode raw) throws ProtocolException {
            super(raw);
            status = required("status", TEXT);
            findings = required("findings", array(Finding::new));
            error = optional("error", AdapterError::new);
        }
    }

    static final class ContentMeta extends WireModel {
        final String sha256;
        final BigInteger sizeBytes;
        final String filename;
        final String mediaType;

        ContentMeta(JsonNode raw) throws ProtocolException {
            super(raw);
            sha256 = required("sha256", TEXT);
            sizeBytes = required("sizeBytes", INTEGER);
            filename = optional("filename", TEXT);
            mediaType = optional("mediaType", TEXT);
        }
    }

    static final class Digest extends WireModel {
        final String algorithm;
        final String value;

        Digest(JsonNode raw) throws ProtocolException {
            super(raw);
            algorithm = required("algorithm", TEXT);
            value = required("value", TEXT);
        }
    }

    static final class Finding extends WireModel {
        final String id;
        final String type;
        final String severity;
        final String title;
        final String description;
        final Artifact artifact;
        final List<String> identifiers;
        final JsonNode metadata;

        Finding(JsonNode raw) throws ProtocolException {
            super(raw);
            id = required("id", TEXT);
            type = required("type", TEXT);
            severity = required("severity", TEXT);
            title = required("title", TEXT);
            description = optional("description", TEXT);
            artifact = optional("artifact", Artifact::new);
            identifiers = optional("identifiers", array(TEXT));
            metadata = optional("metadata", OBJECT);
        }
    }

    static final class Gateway extends WireModel {
        final String instanceId;
        final String version;
        final GatewayConfiguration _configuration;

        Gateway(JsonNode raw) throws ProtocolException {
            super(raw);
            instanceId = required("instanceId", TEXT);
            version = required("version", TEXT);
            _configuration = required("configuration", GatewayConfiguration::new);
        }
    }

    static final class GatewayConfiguration extends WireModel {
        final String revision;
        final String snapshotRef;

        GatewayConfiguration(JsonNode raw) throws ProtocolException {
            super(raw);
            revision = required("revision", TEXT);
            snapshotRef = required("snapshotRef", TEXT);
        }
    }

    static final class HealthResponse extends WireModel {
        final String status;
        final String instanceId;
        final String version;

        HealthResponse(JsonNode raw) throws ProtocolException {
            super(raw);
            status = required("status", TEXT);
            instanceId = required("instanceId", TEXT);
            version = required("version", TEXT);
        }
    }

    static final class Policy extends WireModel {
        final String id;
        final String version;

        Policy(JsonNode raw) throws ProtocolException {
            super(raw);
            id = required("id", TEXT);
            version = required("version", TEXT);
        }
    }

    static final class PolicyReport extends WireModel {
        final String schemaVersion;
        final String id;
        final String submissionId;
        final String aggregateReportId;
        final Policy policy;
        final Artifact artifact;
        final String evaluationStatus;
        final String evidenceStatus;
        final String policyVerdict;
        final List<String> unresolvedRules;
        final List<PolicyTriggeredRule> violations;
        final List<PolicyTriggeredRule> annotations;

        PolicyReport(JsonNode raw) throws ProtocolException {
            super(raw);
            schemaVersion = required("schemaVersion", TEXT);
            id = required("id", TEXT);
            submissionId = required("submissionId", TEXT);
            aggregateReportId = optional("aggregateReportId", TEXT);
            policy = required("policy", Policy::new);
            artifact = required("artifact", Artifact::new);
            evaluationStatus = required("evaluationStatus", TEXT);
            evidenceStatus = required("evidenceStatus", TEXT);
            policyVerdict = required("policyVerdict", TEXT);
            unresolvedRules = optional("unresolvedRules", array(TEXT));
            violations = required("violations", array(PolicyTriggeredRule::new));
            annotations = required("annotations", array(PolicyTriggeredRule::new));
        }
    }

    static final class PolicyRuleEvidence extends WireModel {
        final String type;
        final String capability;
        final String check;
        final String provider;
        final String providerRunId;
        final String providerReportId;
        final String findingId;
        final String status;
        final String errorCode;

        PolicyRuleEvidence(JsonNode raw) throws ProtocolException {
            super(raw);
            type = required("type", TEXT);
            capability = optional("capability", TEXT);
            check = optional("check", TEXT);
            provider = required("provider", TEXT);
            providerRunId = optional("providerRunId", TEXT);
            providerReportId = optional("providerReportId", TEXT);
            findingId = optional("findingId", TEXT);
            status = optional("status", TEXT);
            errorCode = optional("errorCode", TEXT);
        }
    }

    static final class PolicyRuleMatch extends WireModel {
        final Artifact artifact;
        final List<String> dependencyPath;
        final List<PolicyRuleEvidence> evidence;

        PolicyRuleMatch(JsonNode raw) throws ProtocolException {
            super(raw);
            artifact = required("artifact", Artifact::new);
            dependencyPath = optional("dependencyPath", array(TEXT));
            evidence = required("evidence", array(PolicyRuleEvidence::new));
        }
    }

    static final class PolicyTriggeredRule extends WireModel {
        final String id;
        final String description;
        final List<PolicyRuleMatch> matches;

        PolicyTriggeredRule(JsonNode raw) throws ProtocolException {
            super(raw);
            id = required("id", TEXT);
            description = optional("description", TEXT);
            matches = required("matches", array(PolicyRuleMatch::new));
        }
    }

    static final class Provider extends WireModel {
        final String slug;
        final String adapterVersion;
        final Boolean available;
        final Boolean eligible;
        final Boolean selected;
        final List<String> matchedCapabilities;
        final List<String> reasons;
        final String providerRunId;

        Provider(JsonNode raw) throws ProtocolException {
            super(raw);
            slug = required("slug", TEXT);
            adapterVersion = required("adapterVersion", TEXT);
            available = required("available", BOOLEAN);
            eligible = required("eligible", BOOLEAN);
            selected = required("selected", BOOLEAN);
            matchedCapabilities = required("matched_capabilities", array(TEXT));
            reasons = required("reasons", array(TEXT));
            providerRunId = optional("providerRunId", TEXT);
        }
    }

    static final class ProviderReport extends WireModel {
        final String schemaVersion;
        final String id;
        final String providerRunId;
        final String provider;
        final String adapterVersion;
        final Map<String, CapabilityReport> capabilities;
        final String providerVerdict;
        final JsonNode responseMetadata;
        final String rawEvidenceRef;

        ProviderReport(JsonNode raw) throws ProtocolException {
            super(raw);
            schemaVersion = required("schemaVersion", TEXT);
            id = required("id", TEXT);
            providerRunId = required("providerRunId", TEXT);
            provider = required("provider", TEXT);
            adapterVersion = required("adapterVersion", TEXT);
            capabilities = required("capabilities", map(CapabilityReport::new));
            providerVerdict = optional("providerVerdict", nullable(TEXT));
            responseMetadata = optional("responseMetadata", OBJECT);
            rawEvidenceRef = optional("rawEvidenceRef", TEXT);
        }
    }

    static final class ProviderRun extends WireModel {
        final String id;
        final String provider;
        final String status;
        final String startedAt;
        final String completedAt;
        final BigInteger durationMs;
        final String reportId;
        final RunError error;

        ProviderRun(JsonNode raw) throws ProtocolException {
            super(raw);
            id = required("id", TEXT);
            provider = required("provider", TEXT);
            status = required("status", TEXT);
            startedAt = required("startedAt", TEXT);
            completedAt = required("completedAt", nullable(TEXT));
            durationMs = required("durationMs", INTEGER);
            reportId = required("reportId", nullable(TEXT));
            error = optional("error", RunError::new);
        }
    }

    static final class ProviderSummary extends WireModel {
        final BigInteger selected;
        final BigInteger completed;
        final BigInteger partial;
        final BigInteger undetermined;
        final BigInteger errored;

        ProviderSummary(JsonNode raw) throws ProtocolException {
            super(raw);
            selected = required("selected", INTEGER);
            completed = required("completed", INTEGER);
            partial = required("partial", INTEGER);
            undetermined = required("undetermined", INTEGER);
            errored = required("errored", INTEGER);
        }
    }

    static final class ReadyResponse extends WireModel {
        final String status;
        final String instanceId;

        ReadyResponse(JsonNode raw) throws ProtocolException {
            super(raw);
            status = required("status", TEXT);
            instanceId = required("instanceId", TEXT);
        }
    }

    static final class ReportPolicy extends WireModel {
        final String id;
        final String version;
        final List<String> capabilities;
        final BigInteger evaluationDeadlineMs;

        ReportPolicy(JsonNode raw) throws ProtocolException {
            super(raw);
            id = required("id", TEXT);
            version = required("version", TEXT);
            capabilities = required("capabilities", array(TEXT));
            evaluationDeadlineMs = required("evaluationDeadlineMs", INTEGER);
        }
    }

    static final class ReportSubmission extends WireModel {
        final String id;
        final String acceptedAt;

        ReportSubmission(JsonNode raw) throws ProtocolException {
            super(raw);
            id = required("id", TEXT);
            acceptedAt = required("acceptedAt", TEXT);
        }
    }

    static final class RunError extends WireModel {
        final String code;
        final String message;
        final Boolean retryable;

        RunError(JsonNode raw) throws ProtocolException {
            super(raw);
            code = required("code", TEXT);
            message = required("message", TEXT);
            retryable = required("retryable", BOOLEAN);
        }
    }

    static final class Submission extends WireModel {
        final String schemaVersion;
        final String id;
        final String status;
        final String reason;
        final BigInteger attempts;
        final BigInteger interruptions;
        final String acceptedAt;
        final String completedAt;
        final Artifact artifact;
        final Policy policy;
        final ProviderSummary providerSummary;
        final String evidenceStatus;
        final String policyVerdict;
        final List<ProviderReport> reports;
        final AggregateReport aggregateReport;
        final PolicyReport policyReport;
        final String error;

        Submission(JsonNode raw) throws ProtocolException {
            super(raw);
            schemaVersion = required("schemaVersion", TEXT);
            id = required("id", TEXT);
            status = required("status", TEXT);
            reason = optional("reason", TEXT);
            attempts = optional("attempts", INTEGER);
            interruptions = optional("interruptions", INTEGER);
            acceptedAt = required("acceptedAt", TEXT);
            completedAt = optional("completedAt", TEXT);
            artifact = required("artifact", Artifact::new);
            policy = optional("policy", Policy::new);
            providerSummary = optional("providerSummary", ProviderSummary::new);
            evidenceStatus = optional("evidenceStatus", TEXT);
            policyVerdict = optional("policyVerdict", TEXT);
            reports = optional("reports", array(ProviderReport::new));
            aggregateReport = optional("aggregateReport", AggregateReport::new);
            policyReport = optional("policyReport", PolicyReport::new);
            error = optional("error", TEXT);
        }
    }
}
