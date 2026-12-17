// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Errors.withContext;
import static org.eclipse.scintx.sdk.GatewayHttp.checkInterrupted;
import static org.eclipse.scintx.sdk.GatewayHttp.deadline;
import static org.eclipse.scintx.sdk.GatewayHttp.retryDelayMillis;

import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Flow;
import java.util.function.Consumer;
import javax.net.ssl.SSLHandshakeException;
import org.eclipse.scintx.sdk.Artifact.ArtifactInput;
import org.eclipse.scintx.sdk.Artifact.ContentArtifact;
import org.eclipse.scintx.sdk.Policy.PolicyReport;
import org.eclipse.scintx.sdk.Reports.AggregateReport;
import org.eclipse.scintx.sdk.UploadSource.UploadSourceException;

/** Submit a single artifact or resume a job by ID. */
public final class Submissions {
    private final GeneratedOperations api;

    Submissions(GeneratedOperations api) {
        this.api = api;
    }

    /** Submit once without repeating an ambiguous POST. */
    public SubmissionHandle create(ArtifactInput artifact)
            throws IOException, InterruptedException {
        return create(artifact, Long.MAX_VALUE);
    }

    SubmissionHandle create(ArtifactInput artifact, long end)
            throws IOException, InterruptedException {
        Objects.requireNonNull(artifact, "artifact");
        GatewayHttp.checkInterrupted();
        var request = new SubmissionRequest(artifact);
        try {
            var response = api.createSubmission(request, request.mediaType, end);
            var sub = SubmissionValidation.snapshot(response.decode(), null);
            if (!sub.id()
                    .matches("submission-[0-9a-f]{" + Constants.SUBMISSION_ID_HEX_LENGTH + "}")) {
                throw new ProtocolException("Invalid gateway receipt ID");
            }
            var location = response.raw().headers().firstValue("Location").orElse(null);
            return new SubmissionHandle(sub.id(), sub, location);
        } catch (HttpStatusException ex) {
            // A storage write can commit before it reports failure. A proxy can also
            // lose the response after forwarding the create.
            if (Constants.AMBIGUOUS_SUBMISSION_STATUSES.contains(ex.status)) {
                throw new AmbiguousSubmissionException(ex);
            }
            throw ex;
        } catch (ConnectException | UnknownHostException | NoRouteToHostException
                | SSLHandshakeException | HttpConnectTimeoutException ex) {
            // A late handshake failure can also occur after the upload has begun.
            if (request.started) {
                throw new AmbiguousSubmissionException(ex);
            }
            if (ex instanceof HttpConnectTimeoutException timeout) {
                if (request.requestLimited) {
                    throw new RequestTimeoutException(null, null, timeout);
                }
                throw withContext(ex, null, null, end);
            }
            throw new TransportException(null, null, ex);
        } catch (RequestTimeoutException | PollTimeoutException | AmbiguousSubmissionException
                | UploadSourceException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new AmbiguousSubmissionException(ex);
        }
    }

    public SubmissionHandle get(String id) {
        if (SubmissionValidation.invalidId(id)) {
            throw new IllegalArgumentException("Submission ID is required");
        }
        return new SubmissionHandle(id, null, null);
    }

    private static final class SubmissionRequest extends GatewayHttp.TimedBody {
        private final BodyPublisher body;
        private final String mediaType;
        private volatile boolean started;

        private SubmissionRequest(ArtifactInput artifact) throws IOException {
            if (artifact instanceof ContentArtifact upload) {
                String boundary = "scintx-" + UUID.randomUUID();
                mediaType = "multipart/form-data; boundary=" + boundary;
                body = multipart(upload.source, boundary);
            } else {
                mediaType = Constants.JSON_MEDIA_TYPE;
                body = BodyPublishers.ofByteArray(Artifact.encode(artifact));
            }
        }

        @Override
        public long contentLength() {
            return body.contentLength();
        }

        @Override
        public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
            started = true;
            body.subscribe(subscriber);
        }

        private static BodyPublisher multipart(UploadSource upload, String boundary) {
            String prefix = "--" + boundary
                    + "\r\nContent-Disposition: form-data; name=\"content\"; filename=\""
                    + upload.filename + "\"\r\nContent-Type: " + upload.mediaType + "\r\n\r\n";
            return BodyPublishers.concat(BodyPublishers.ofString(prefix), upload.body,
                    BodyPublishers.ofString("\r\n--" + boundary + "--\r\n"));
        }
    }

    /**
     * A submission ID, the original receipt if known, and reads bound to that ID.
     */
    public final class SubmissionHandle {
        private final String id;
        private final Submission receipt;
        private final String location;

        private SubmissionHandle(String id, Submission receipt, String location) {
            this.id = id;
            this.receipt = receipt;
            this.location = location;
        }

        public String id() {
            return id;
        }

        /** Original creation receipt, or null for a handle bound with get(id). */
        public Submission acceptedSnapshot() {
            return receiptCopy();
        }

        /** First raw Location header, or null. The SDK never uses it for requests. */
        public String location() {
            return location;
        }

        // Each public observation owns its mutable Jackson tree, including on failure.
        Submission receiptCopy() {
            return receipt == null ? null : new Submission(receipt.wire().deepCopy());
        }

        Submission read(long end) throws IOException, InterruptedException {
            return SubmissionValidation.snapshot(api.getSubmission(id, end).decode(), id);
        }

        public Submission fetch() throws IOException, InterruptedException {
            return fetch(null);
        }

        public Submission fetch(Consumer<Submission> onComplete)
                throws IOException, InterruptedException {
            Submission sub;
            try {
                sub = read(Long.MAX_VALUE);
                checkInterrupted();
            } catch (IOException ex) {
                throw withContext(ex, id, receiptCopy(), Long.MAX_VALUE);
            } catch (InterruptedException ex) {
                throw new PollInterruptedException(id, receiptCopy(), ex);
            }
            if (onComplete != null && sub.isTerminal()) {
                onComplete.accept(sub);
            }
            return sub;
        }

        public Submission waitForCompletion() throws IOException, InterruptedException {
            return waitForCompletion(WaitOptions.defaults(), null);
        }

        public Submission waitForCompletion(WaitOptions options)
                throws IOException, InterruptedException {
            return waitForCompletion(options, null);
        }

        public Submission waitForCompletion(Consumer<Submission> onComplete)
                throws IOException, InterruptedException {
            return waitForCompletion(WaitOptions.defaults(), onComplete);
        }

        public Submission waitForCompletion(WaitOptions options, Consumer<Submission> onComplete)
                throws IOException, InterruptedException {
            return Polling.waitUntil(this, options, deadline(options.deadline()), onComplete);
        }

        /**
         * Read the stored aggregate report. A {@link HttpStatusException} retains the
         * gateway problem for a pending report (409) or an unknown submission (404).
         */
        public AggregateReport fetchAggregateReport() throws IOException, InterruptedException {
            try {
                var report = api.getAggregateReport(id, Long.MAX_VALUE).decode();
                SubmissionValidation.checkAggregateIdentity(report, id);
                return new AggregateReport(report.raw);
            } catch (IOException ex) {
                throw withContext(ex, id, receiptCopy(), Long.MAX_VALUE);
            } catch (InterruptedException ex) {
                throw new PollInterruptedException(id, receiptCopy(), ex);
            }
        }

        /**
         * Read the gateway policy report for this submission. Throws
         * {@link PolicyReportPendingException} until the submission is terminal. A
         * terminal snapshot carries the same report as
         * {@link Submission#policyReport()}.
         */
        public PolicyReport fetchPolicyReport() throws IOException, InterruptedException {
            return readPolicyReport(Long.MAX_VALUE, receiptCopy());
        }

        PolicyReport readPolicyReport(long end, Submission last)
                throws IOException, InterruptedException {
            try {
                var policy = PolicyValidation.checkReport(api.getPolicyReport(id, end).decode(),
                        id);
                if (last != null) {
                    PolicyValidation.checkFetched(last.wire(), policy.wire());
                }
                checkInterrupted();
                if (System.nanoTime() >= end) {
                    throw new HttpTimeoutException("Policy read exceeded the assessment deadline");
                }
                return policy;
            } catch (InterruptedException ex) {
                throw new PollInterruptedException(id, last, ex);
            } catch (IOException failure) {
                var error = withContext(failure, id, last, end);
                if (error instanceof HttpStatusException ex
                        && ex.status == Constants.POLICY_PENDING_STATUS) {
                    long delay = retryDelayMillis(ex.retryAfter,
                            Constants.DEFAULT_PENDING_RETRY_MS);
                    throw new PolicyReportPendingException(id, last, Duration.ofMillis(delay), ex);
                }
                throw error;
            }
        }
    }
}
