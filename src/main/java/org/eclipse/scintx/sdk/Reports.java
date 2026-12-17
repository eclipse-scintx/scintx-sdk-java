// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.GatewayJson.fields;
import static org.eclipse.scintx.sdk.GatewayJson.items;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.eclipse.scintx.sdk.Evidence.Finding;

/** Gateway aggregate reports and provider results in wire order. */
public final class Reports {
    private Reports() {
    }

    /** Status of one capability in a provider report. */
    public enum CapabilityStatus {
        COMPLETED("completed"), PARTIAL("partial"), UNDETERMINED("undetermined"), ERRORED(
                "errored"), UNKNOWN(null);

        private final String wire;

        CapabilityStatus(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static CapabilityStatus fromWire(String value) {
            for (var status : values()) {
                if (status.wire != null && status.wire.equals(value)) {
                    return status;
                }
            }
            return UNKNOWN;
        }
    }

    /** Status of one check. Only evaluated checks contribute findings. */
    public enum CheckStatus {
        EVALUATED("evaluated"), NOT_EVALUATED("not_evaluated"), ERRORED("errored"), UNKNOWN(null);

        private final String wire;

        CheckStatus(String wire) {
            this.wire = wire;
        }

        public String wireValue() {
            return wire;
        }

        public static CheckStatus fromWire(String value) {
            for (var status : values()) {
                if (status.wire != null && status.wire.equals(value)) {
                    return status;
                }
            }
            return UNKNOWN;
        }
    }

    public record CheckError(String code, String message, boolean retryable) {
    }

    public record CheckReport(JsonNode wire) {
        public CheckStatus status() {
            return CheckStatus.fromWire(statusText());
        }

        public String statusText() {
            return wire.path("status").textValue();
        }

        public List<Finding> findings() {
            return items(wire.path("findings"), Finding::new);
        }

        public Optional<CheckError> error() {
            var error = wire.path("error");
            return error.isObject()
                    ? Optional.of(new CheckError(error.path("code").textValue(),
                            error.path("message").textValue(),
                            error.path("retryable").booleanValue()))
                    : Optional.empty();
        }

        public boolean isEvaluated() {
            return status() == CheckStatus.EVALUATED;
        }
    }

    public record CapabilityReport(JsonNode wire) {
        public CapabilityStatus status() {
            return CapabilityStatus.fromWire(statusText());
        }

        public String statusText() {
            return wire.path("status").textValue();
        }

        public Map<String, CheckReport> checks() {
            return fields(wire.path("checks"), CheckReport::new);
        }
    }

    public record ProviderReport(JsonNode wire) {
        public String schemaVersion() {
            return wire.path("schemaVersion").textValue();
        }

        public String id() {
            return wire.path("id").textValue();
        }

        public String provider() {
            return wire.path("provider").textValue();
        }

        public String providerRunId() {
            return wire.path("providerRunId").textValue();
        }

        public String adapterVersion() {
            return wire.path("adapterVersion").textValue();
        }

        public String providerVerdict() {
            return wire.path("providerVerdict").textValue();
        }

        public JsonNode responseMetadata() {
            return wire.path("responseMetadata");
        }

        public String rawEvidenceRef() {
            return wire.path("rawEvidenceRef").textValue();
        }

        public Map<String, CapabilityReport> capabilities() {
            return fields(wire.path("capabilities"), CapabilityReport::new);
        }
    }

    /**
     * Provider selection, execution outcomes and normalized evidence in gateway
     * order.
     */
    public static final class AggregateReport {
        private final JsonNode wire;

        AggregateReport(JsonNode wire) {
            this.wire = wire;
        }

        public JsonNode wire() {
            return wire;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof AggregateReport report && wire.equals(report.wire);
        }

        @Override
        public int hashCode() {
            return wire.hashCode();
        }

        /** Validate a saved aggregate report for the given submission. */
        public static AggregateReport parse(JsonNode saved, String submissionId)
                throws ProtocolException {
            var model = new GeneratedModels.AggregateReport(GatewayJson.savedCopy(saved));
            SubmissionValidation.checkAggregateIdentity(model, submissionId);
            return new AggregateReport(model.raw);
        }

        public String schemaVersion() {
            return wire.path("schemaVersion").textValue();
        }

        public String id() {
            return wire.path("id").textValue();
        }

        public JsonNode submission() {
            return wire.path("submission");
        }

        public String submissionId() {
            return submission().path("id").textValue();
        }

        public Artifact artifact() {
            return new Artifact(wire.path("artifact"));
        }

        public JsonNode gateway() {
            return wire.path("gateway");
        }

        public JsonNode policy() {
            return wire.path("policy");
        }

        public List<JsonNode> providers() {
            return items(wire.path("providers"), Function.identity());
        }

        public List<JsonNode> providerRuns() {
            return items(wire.path("providerRuns"), Function.identity());
        }

        public List<ProviderReport> providerReports() {
            return items(wire.path("providerReports"), ProviderReport::new);
        }
    }

    public record ProviderSummary(BigInteger selected, BigInteger completed, BigInteger partial,
            BigInteger undetermined, BigInteger errored) {
    }

    static Optional<ProviderSummary> providerSummary(JsonNode summary) {
        if (!summary.isObject()) {
            return Optional.empty();
        }
        return Optional.of(new ProviderSummary(summary.path("selected").bigIntegerValue(),
                summary.path("completed").bigIntegerValue(),
                summary.path("partial").bigIntegerValue(),
                summary.path("undetermined").bigIntegerValue(),
                summary.path("errored").bigIntegerValue()));
    }
}
