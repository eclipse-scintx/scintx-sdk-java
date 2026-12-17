// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.GatewayHttp.deadline;

import java.io.IOException;
import java.util.function.Consumer;
import org.eclipse.scintx.sdk.Artifact.ArtifactInput;
import org.eclipse.scintx.sdk.Policy.PolicyReport;
import org.eclipse.scintx.sdk.Policy.PolicyVerdict;

/** Submit and wait for completion, optionally retrieving the policy report. */
public final class Assessments {
    private final Submissions submissions;

    Assessments(Submissions submissions) {
        this.submissions = submissions;
    }

    /** A terminal submission and the gateway policy report for it. */
    public record Assessment(Submission submission, PolicyReport policyReport) {
        public PolicyVerdict verdict() {
            return policyReport.policyVerdict();
        }
    }

    public Submission run(ArtifactInput artifact) throws IOException, InterruptedException {
        return run(artifact, WaitOptions.defaults(), null);
    }

    public Submission run(ArtifactInput artifact, WaitOptions options)
            throws IOException, InterruptedException {
        return run(artifact, options, null);
    }

    public Submission run(ArtifactInput artifact, WaitOptions options,
            Consumer<Submission> onComplete) throws IOException, InterruptedException {
        long end = deadline(options.deadline());
        return Polling.waitUntil(submissions.create(artifact, end), options, end, onComplete);
    }

    /** Submit, wait for a terminal state, then read the gateway policy report. */
    public Assessment evaluate(ArtifactInput artifact) throws IOException, InterruptedException {
        return evaluate(artifact, WaitOptions.defaults(), null);
    }

    public Assessment evaluate(ArtifactInput artifact, WaitOptions options)
            throws IOException, InterruptedException {
        return evaluate(artifact, options, null);
    }

    public Assessment evaluate(ArtifactInput artifact, WaitOptions options,
            Consumer<Assessment> onComplete) throws IOException, InterruptedException {
        long end = deadline(options.deadline());
        var handle = submissions.create(artifact, end);
        var submission = Polling.waitUntil(handle, options, end, null);
        var policy = handle.readPolicyReport(end, submission);
        var assessment = new Assessment(submission, policy);
        if (onComplete != null) {
            onComplete.accept(assessment);
        }
        return assessment;
    }
}
