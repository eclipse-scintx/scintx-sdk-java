// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0

import org.eclipse.scintx.sdk.Artifact.PurlArtifact;
import org.eclipse.scintx.sdk.Config;
import org.eclipse.scintx.sdk.ScintxClient;

class Assess {
    public static void main(String[] args) throws Exception {
        var config = Config.builder(System.getenv("SCINTX_BASE_URL"))
                .token(System.getenv("SCINTX_TOKEN")).allowInsecureHttp(
                        Boolean.parseBoolean(System.getenv("SCINTX_ALLOW_INSECURE_HTTP")))
                .build();
        try (var client = new ScintxClient(config)) {
            var result = client.assessments().evaluate(new PurlArtifact("pkg:npm/lodash@4.17.20"));
            System.out.println(result.submission().id() + " " + result.submission().status());
            for (var report : result.submission().reports()) {
                var verdict = report.providerVerdict();
                System.out
                        .println(report.provider() + " " + (verdict != null ? verdict : "(none)"));
            }
            System.out.println(result.verdict() + " " + result.policyReport().evidenceStatus());
        }
    }
}
