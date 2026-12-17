// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.util.Set;

/** Client defaults and gateway limits. Durations are in milliseconds. */
final class Constants {
    static final int DEFAULT_TIMEOUT_MS = 10000;
    static final int DEFAULT_MAX_RETRIES = 2;
    static final boolean DEFAULT_ALLOW_INSECURE_HTTP = false;
    static final int MAX_RETRIES = 5;
    static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    static final int MAX_PROBLEM_BYTES = 8 * 1024;

    static final int INITIAL_RETRY_DELAY_MS = 100;
    static final int RETRY_MULTIPLIER = 2;
    static final int MAX_RETRY_DELAY_MS = 2000;
    static final int MAX_RETRY_AFTER_DIGITS = 6;
    static final int DEFAULT_PENDING_RETRY_MS = 1000;
    static final Set<Integer> RETRYABLE_READ_STATUSES = Set.of(429, 502, 503, 504);
    static final Set<Integer> AMBIGUOUS_SUBMISSION_STATUSES = Set.of(500, 502, 504);
    static final int POLICY_PENDING_STATUS = 409;

    static final int MAX_FILENAME_BYTES = 255;
    static final int MAX_MEDIA_TYPE_BYTES = 128;
    static final String DEFAULT_FILENAME = "artifact.bin";
    static final String DEFAULT_MEDIA_TYPE = "application/octet-stream";
    static final String JSON_MEDIA_TYPE = "application/json";
    static final String DEFAULT_PROBLEM_TITLE = "http_error";
    static final int SUBMISSION_ID_HEX_LENGTH = 32;
    static final int SHA256_HEX_LENGTH = 64;
    static final int SHA384_HEX_LENGTH = 96;
    static final int SHA512_HEX_LENGTH = 128;

    static final int DEFAULT_DEADLINE_MS = 30000;
    static final int DEFAULT_POLL_INTERVAL_MS = 150;
    static final double POLL_MULTIPLIER = 1.4;
    static final int MAX_POLL_INTERVAL_MS = 2000;

    private Constants() {
    }
}
