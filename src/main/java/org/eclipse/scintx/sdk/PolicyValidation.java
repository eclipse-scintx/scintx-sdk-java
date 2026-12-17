// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.eclipse.scintx.sdk.Policy.PolicyReport;

/**
 * Check the identity and consistency of embedded and separately fetched
 * reports.
 */
final class PolicyValidation {
    private PolicyValidation() {
    }

    static PolicyReport checkReport(GeneratedModels.PolicyReport model, String submissionId)
            throws ProtocolException {
        validate(model, submissionId);
        return Policy.report(model.raw);
    }

    static void validate(GeneratedModels.PolicyReport model, String submissionId)
            throws ProtocolException {
        if (!submissionId.equals(model.submissionId)) {
            throw new ProtocolException("Policy report does not match the submission");
        }
        if (model.id.isBlank() || model.policy.id.isBlank() || model.policy.version.isBlank()
                || model.aggregateReportId != null && model.aggregateReportId.isBlank()) {
            throw new ProtocolException("Invalid gateway policy identity");
        }
        Artifact.validate(model.artifact);
        for (var rules : List.of(model.violations, model.annotations)) {
            for (var rule : rules) {
                if (rule.id.isBlank()) {
                    throw new ProtocolException("Invalid policy rule ID");
                }
                for (var match : rule.matches) {
                    Artifact.validate(match.artifact);
                }
            }
        }
    }

    static void checkSummary(JsonNode snapshot, JsonNode policy) throws ProtocolException {
        for (String field : List.of("policyVerdict", "evidenceStatus")) {
            if (snapshot.has(field) && !snapshot.get(field).equals(policy.get(field))) {
                throw new ProtocolException("Policy report disagrees with " + field);
            }
        }
        if (snapshot.has("aggregateReport") && policy.has("aggregateReportId")
                && !snapshot.at("/aggregateReport/id").equals(policy.get("aggregateReportId"))) {
            throw new ProtocolException("Policy report refers to another aggregate report");
        }
    }

    static void checkFetched(JsonNode snapshot, JsonNode policy) throws ProtocolException {
        checkSummary(snapshot, policy);
        if (snapshot.has("policyReport") && !snapshot.path("policyReport").equals(policy)) {
            throw new ProtocolException("Stored and embedded policy reports disagree");
        }
    }
}
