// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.time.Duration;

/**
 * Immutable client configuration. Prefer a separate builder for each client.
 */
public final class Config {
    private final String baseUrl;
    private final String token;
    private final Duration timeout;
    private final int maxRetries;
    private final Duration uploadTimeout;
    private final boolean allowInsecureHttp;

    private Config(Builder builder) {
        baseUrl = builder.baseUrl;
        token = builder.token;
        timeout = builder.timeout;
        maxRetries = builder.maxRetries;
        uploadTimeout = builder.uploadTimeout == null ? timeout : builder.uploadTimeout;
        allowInsecureHttp = builder.allowInsecureHttp;
        GatewayHttp.validateEndpoint(baseUrl, token, allowInsecureHttp);
        if (!positive(timeout) || !positive(uploadTimeout) || maxRetries < 0
                || maxRetries > Constants.MAX_RETRIES) {
            throw new IllegalArgumentException("Invalid request timeout or retry count");
        }
    }

    private static boolean positive(Duration timeout) {
        return timeout != null && !timeout.isZero() && !timeout.isNegative();
    }

    public static Builder builder(String baseUrl) {
        return new Builder(baseUrl);
    }

    public static Config local(String baseUrl) {
        return builder(baseUrl).build();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String token() {
        return token;
    }

    public Duration timeout() {
        return timeout;
    }

    public int maxRetries() {
        return maxRetries;
    }

    public Duration uploadTimeout() {
        return uploadTimeout;
    }

    public boolean allowInsecureHttp() {
        return allowInsecureHttp;
    }

    @Override
    public String toString() {
        return "Config[baseUrl=" + baseUrl + ", timeout=" + timeout + ", maxRetries=" + maxRetries
                + ", uploadTimeout=" + uploadTimeout + "]";
    }

    /** Omitted upload timeouts inherit the final request timeout at build time. */
    public static final class Builder {
        private final String baseUrl;
        private String token;
        private Duration timeout = Duration.ofMillis(Constants.DEFAULT_TIMEOUT_MS);
        private int maxRetries = Constants.DEFAULT_MAX_RETRIES;
        private Duration uploadTimeout;
        private boolean allowInsecureHttp = Constants.DEFAULT_ALLOW_INSECURE_HTTP;

        private Builder(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public Builder token(String token) {
            this.token = token;
            return this;
        }

        public Builder timeout(Duration timeout) {
            this.timeout = timeout;
            return this;
        }

        public Builder maxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
            return this;
        }

        public Builder uploadTimeout(Duration uploadTimeout) {
            if (uploadTimeout == null) {
                throw new IllegalArgumentException("Upload timeout is required");
            }
            this.uploadTimeout = uploadTimeout;
            return this;
        }

        /** Only enable for local development with disposable credentials. */
        public Builder allowInsecureHttp(boolean allowInsecureHttp) {
            this.allowInsecureHttp = allowInsecureHttp;
            return this;
        }

        public Config build() {
            return new Config(this);
        }
    }
}
