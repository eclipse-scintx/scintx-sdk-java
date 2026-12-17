// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.GatewayJson.items;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.eclipse.scintx.sdk.Reports.CapabilityReport;
import org.eclipse.scintx.sdk.Reports.CapabilityStatus;
import org.eclipse.scintx.sdk.Reports.CheckError;
import org.eclipse.scintx.sdk.Reports.CheckReport;
import org.eclipse.scintx.sdk.Reports.CheckStatus;
import org.eclipse.scintx.sdk.Reports.ProviderReport;
import org.eclipse.scintx.sdk.Submission.SubmissionStatus;

/** Findings and checks attributed to their provider runs in gateway order. */
public final class Evidence {
    private Evidence() {
    }

    /** Gateway severity levels ordered from least to most severe. */
    public enum Severity {
        INFO("info"), LOW("low"), MEDIUM("medium"), HIGH("high"), CRITICAL("critical");

        private final String value;

        Severity(String value) {
            this.value = value;
        }

        public String wireValue() {
            return value;
        }

        public static Optional<Severity> fromWire(String value) {
            for (var level : values()) {
                if (level.value.equals(value)) {
                    return Optional.of(level);
                }
            }
            return Optional.empty();
        }
    }

    public record Finding(JsonNode wire) {
        public String id() {
            return wire.path("id").textValue();
        }

        public String type() {
            return wire.path("type").textValue();
        }

        public String severity() {
            return wire.path("severity").textValue();
        }

        public Optional<Severity> severityLevel() {
            return Severity.fromWire(severity());
        }

        public boolean hasKnownSeverity() {
            return severityLevel().isPresent();
        }

        public boolean severityAtLeast(Severity threshold) {
            Objects.requireNonNull(threshold, "threshold");
            return severityLevel().filter(level -> level.compareTo(threshold) >= 0).isPresent();
        }

        public String title() {
            return wire.path("title").textValue();
        }

        public String description() {
            return wire.path("description").textValue();
        }

        public Optional<Artifact> artifact() {
            var artifact = wire.path("artifact");
            return artifact.isObject() ? Optional.of(new Artifact(artifact)) : Optional.empty();
        }

        public List<String> identifiers() {
            return items(wire.path("identifiers"), JsonNode::textValue);
        }

        public JsonNode metadata() {
            return wire.path("metadata");
        }
    }

    public record AttributedCheck(ProviderReport report, String capability,
            CapabilityReport coverage, String name, CheckReport check) {
        public String provider() {
            return report.provider();
        }

        public String providerRunId() {
            return report.providerRunId();
        }

        public CapabilityStatus capabilityStatus() {
            return coverage.status();
        }

        public CheckStatus status() {
            return check.status();
        }

        public List<Finding> findings() {
            return check.findings();
        }

        public Optional<CheckError> error() {
            return check.error();
        }

        public boolean isEvaluated() {
            return check.isEvaluated();
        }
    }

    public record AttributedFinding(AttributedCheck check, Finding finding) {
    }

    static List<ProviderReport> reportsFor(Submission submission, String provider) {
        return submission.reports().stream()
                .filter(report -> Objects.equals(provider, report.provider())).toList();
    }

    static List<AttributedCheck> checks(Submission submission) {
        var checks = new ArrayList<AttributedCheck>();
        for (var report : submission.reports()) {
            report.capabilities().forEach(
                    (capability, coverage) -> coverage.checks().forEach((name, check) -> checks
                            .add(new AttributedCheck(report, capability, coverage, name, check))));
        }
        return List.copyOf(checks);
    }

    static List<AttributedFinding> findings(Submission submission) {
        return checks(submission).stream().filter(AttributedCheck::isEvaluated)
                .flatMap(source -> source.findings().stream()
                        .map(finding -> new AttributedFinding(source, finding)))
                .toList();
    }

    static boolean hasEvaluatedCheck(Submission submission, String provider, String capability,
            String name) {
        return reportsFor(submission, provider).stream()
                .map(report -> report.capabilities().get(capability)).filter(Objects::nonNull)
                .map(coverage -> coverage.checks().get(name))
                .anyMatch(check -> check != null && check.isEvaluated());
    }

    static boolean hasCompleteCoverage(Submission submission) {
        if (submission.status() != SubmissionStatus.COMPLETED) {
            return false;
        }
        var reports = submission.reports();
        return !reports.isEmpty() && reports.stream().allMatch(Evidence::hasCompleteCoverage);
    }

    private static boolean hasCompleteCoverage(ProviderReport report) {
        var capabilities = report.capabilities();
        return !capabilities.isEmpty()
                && capabilities.values().stream().allMatch(Evidence::hasCompleteCoverage);
    }

    private static boolean hasCompleteCoverage(CapabilityReport capability) {
        var checks = capability.checks();
        return capability.status() == CapabilityStatus.COMPLETED && !checks.isEmpty()
                && checks.values().stream().allMatch(CheckReport::isEvaluated);
    }

    static boolean hasFindingAtLeast(Submission submission, Severity threshold) {
        return findings(submission).stream()
                .anyMatch(hit -> hit.finding().severityAtLeast(threshold));
    }

    static Optional<Severity> highestSeverity(Submission submission) {
        return findings(submission).stream().map(hit -> hit.finding().severityLevel())
                .flatMap(Optional::stream).max(Comparator.naturalOrder());
    }
}
