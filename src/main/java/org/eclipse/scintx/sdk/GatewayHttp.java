// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Handles bounded gateway exchanges. Only reads may be retried. */
final class GatewayHttp implements GeneratedOperations.Transport {
    private static final DateTimeFormatter RETRY_DATE = DateTimeFormatter
            .ofPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'", Locale.US)
            .withResolverStyle(ResolverStyle.STRICT);
    private final Config config;
    private final HttpClient http;
    private final String base;

    static void validateEndpoint(String baseUrl, String token, boolean allowInsecureHttp) {
        URI uri = validateBaseUrl(baseUrl);
        if (token != null && !token.matches("[\\x21-\\x7e]+")) {
            throw new IllegalArgumentException("Invalid bearer token");
        }
        if (token != null && !allowInsecureHttp && !"https".equals(uri.getScheme())) {
            throw new IllegalArgumentException("Bearer authentication requires HTTPS");
        }
    }

    private static URI validateBaseUrl(String baseUrl) {
        URI uri = URI.create(baseUrl);
        if (!Set.of("http", "https").contains(Objects.toString(uri.getScheme(), ""))
                || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException("Invalid gateway base URL");
        }
        return uri;
    }

    static long retryDelayMillis(String header, long fallback) {
        if (header != null) {
            try {
                if (header.matches("[0-9]{1," + Constants.MAX_RETRY_AFTER_DIGITS + "}")) {
                    return TimeUnit.SECONDS.toMillis(Long.parseLong(header));
                }
                if (header.length() == 29) {
                    var date = LocalDateTime.parse(header, RETRY_DATE);
                    if (date.getYear() > 0) {
                        var remaining = Duration.between(Instant.now(),
                                date.toInstant(ZoneOffset.UTC));
                        return Math.max(0, remaining.toMillis());
                    }
                }
            } catch (DateTimeException | ArithmeticException ignored) {
                /* Use the caller's fallback for an invalid hint. */
            }
        }
        return fallback;
    }

    static HttpClient defaultClient(Config config) {
        var connectTimeout = config.timeout().compareTo(config.uploadTimeout()) > 0
                ? config.timeout()
                : config.uploadTimeout();
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(connectTimeout).build();
    }

    GatewayHttp(Config config, HttpClient http) {
        this.config = Objects.requireNonNull(config);
        this.http = Objects.requireNonNull(http);
        if (http.followRedirects() != HttpClient.Redirect.NEVER) {
            throw new IllegalArgumentException("Injected HTTP client must disable redirects");
        }
        this.base = config.baseUrl().replaceAll("/+$", "");
    }

    static void checkInterrupted() throws InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Gateway operation interrupted");
        }
    }

    /** Start the request budget before the subclass encodes the body. */
    abstract static class TimedBody implements BodyPublisher {
        private final long preparationStart = System.nanoTime();
        boolean requestLimited;
    }

    static long deadline(Duration duration) {
        return deadline(System.nanoTime(), duration);
    }

    private static long deadline(long start, Duration duration) {
        try {
            return Math.addExact(start, duration.toNanos());
        } catch (ArithmeticException ex) {
            return Long.MAX_VALUE;
        }
    }

    @Override
    public HttpResponse<byte[]> send(String method, String path, BodyPublisher publisher,
            String mediaType, long outerDeadline) throws IOException, InterruptedException {
        var budget = mediaType.startsWith("multipart/") ? config.uploadTimeout() : config.timeout();
        long start = publisher instanceof TimedBody body
                ? body.preparationStart
                : System.nanoTime();
        long requestEnd = deadline(start, budget);
        long end = Math.min(outerDeadline, requestEnd);
        if (publisher instanceof TimedBody body) {
            body.requestLimited = requestEnd < outerDeadline;
        }
        for (int attempt = 0;; attempt++) {
            checkInterrupted();
            var request = request(method, path, publisher, mediaType, end,
                    requestEnd < outerDeadline);
            boolean canRetry = method.equals("GET") && attempt < config.maxRetries();
            IOException failure;
            String retryAfter = null;
            try {
                var response = exchange(request, end, requestEnd < outerDeadline);
                if (response.statusCode() >= 200 && response.statusCode() < 300) {
                    return response;
                }
                retryAfter = response.headers().firstValue("Retry-After").orElse(null);
                var error = new HttpStatusException(method, path, response.statusCode(), retryAfter,
                        GatewayJson.problem(response));
                if (!canRetry || !Constants.RETRYABLE_READ_STATUSES.contains(error.status)) {
                    throw error;
                }
                failure = error;
            } catch (HttpStatusException | ProtocolException ex) {
                throw ex;
            } catch (IOException ex) {
                // Save which budget won before attaching the observation's recovery
                // context. A late connect failure can arrive after both deadlines.
                failure = method.equals("GET") && requestEnd < outerDeadline
                        && ex instanceof HttpTimeoutException timeout
                                ? new RequestTimeoutException(null, null, timeout)
                                : ex;
                if (!canRetry) {
                    throw failure;
                }
            }
            long fallback = Math.min(Constants.MAX_RETRY_DELAY_MS,
                    (long) (Constants.INITIAL_RETRY_DELAY_MS
                            * Math.pow(Constants.RETRY_MULTIPLIER, attempt)));
            long wait = TimeUnit.MILLISECONDS.toNanos(retryDelayMillis(retryAfter, fallback));
            if (wait >= end - System.nanoTime()) {
                throw failure;
            }
            TimeUnit.NANOSECONDS.sleep(wait);
        }
    }

    private HttpRequest request(String method, String path, BodyPublisher publisher,
            String mediaType, long end, boolean requestLimited) {
        long left = end - System.nanoTime();
        var builder = HttpRequest.newBuilder(URI.create(base + path))
                .version(HttpClient.Version.HTTP_1_1).header("Accept", Constants.JSON_MEDIA_TYPE)
                .header("User-Agent", "scintx-java/" + Scintx.VERSION);
        // exchange bounds the entire transfer. Racing a second timer at the workflow
        // deadline can make the JDK report a request timeout just before that deadline.
        if (requestLimited) {
            builder.timeout(Duration.ofNanos(Math.max(1, left)));
        }
        if (config.token() != null) {
            builder.header("Authorization", "Bearer " + config.token());
        }
        if (publisher != null) {
            builder.header("Content-Type", mediaType);
        }
        return builder.method(method, publisher == null ? BodyPublishers.noBody() : publisher)
                .build();
    }

    private HttpResponse<byte[]> exchange(HttpRequest request, long end, boolean requestLimited)
            throws IOException, InterruptedException {
        // Wait for the complete body within the same budget, including on Java 17.
        checkInterrupted();
        if (end - System.nanoTime() <= 0) {
            var timeout = new HttpTimeoutException("Request deadline exceeded before dispatch");
            if (request.method().equals("POST")) {
                if (requestLimited) {
                    throw new RequestTimeoutException(null, null, timeout);
                }
                throw new PollTimeoutException(null, null, timeout);
            }
            throw timeout;
        }
        var transfer = http.sendAsync(request, LimitedBody::new);
        try {
            return transfer.get(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException | InterruptedException ex) {
            boolean cancelled = transfer.cancel(true);
            boolean post = request.method().equals("POST");
            if (ex instanceof InterruptedException interrupted) {
                if (!post) {
                    throw interrupted;
                }
                Thread.currentThread().interrupt();
            }
            // A completed response or explicit failure wins the race with cancellation.
            if (post && !cancelled && transfer.isDone() && !transfer.isCancelled()) {
                try {
                    return transfer.join();
                } catch (CompletionException failure) {
                    throw Errors.transferFailure(failure.getCause());
                }
            }
            if (ex instanceof TimeoutException) {
                throw new HttpTimeoutException("Request deadline exceeded");
            }
            throw new AmbiguousSubmissionException(ex);
        } catch (CancellationException ex) {
            throw new IOException("Gateway transfer cancelled", ex);
        } catch (ExecutionException ex) {
            throw Errors.transferFailure(ex.getCause());
        }
    }
}
