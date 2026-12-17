// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.FileNotFoundException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Prepare byte arrays, files and caller-owned streams without consuming an
 * upload twice.
 */
public final class UploadSource {
    final BodyPublisher body;
    final String filename;
    final String mediaType;

    private UploadSource(BodyPublisher body, String filename, String mediaType) {
        this.body = body;
        this.filename = filename == null
                ? Constants.DEFAULT_FILENAME
                : filename.replace("\"", "%22");
        this.mediaType = mediaType == null ? Constants.DEFAULT_MEDIA_TYPE : mediaType;
        if (this.filename.isBlank() || this.filename.equals(".") || this.filename.equals("..")
                || this.filename
                        .getBytes(StandardCharsets.UTF_8).length > Constants.MAX_FILENAME_BYTES
                || this.filename.chars().anyMatch(Character::isISOControl)
                || this.filename.indexOf('/') >= 0 || this.filename.indexOf('\\') >= 0) {
            throw new IllegalArgumentException(
                    "Use a filename up to " + Constants.MAX_FILENAME_BYTES
                            + " UTF-8 bytes without directories or control characters");
        }
        if (this.mediaType.getBytes(StandardCharsets.UTF_8).length > Constants.MAX_MEDIA_TYPE_BYTES
                || !this.mediaType.matches(
                        "[!#$%&'*+.^_`|~a-zA-Z0-9-]+/[!#$%&'*+.^_`|~a-zA-Z0-9-]+(?:;[ -~]+)?")) {
            throw new IllegalArgumentException("Invalid content media type");
        }
    }

    static UploadSource of(byte[] bytes, String filename, String mediaType) {
        return new UploadSource(BodyPublishers.ofByteArray(bytes.clone()), filename, mediaType);
    }

    static UploadSource of(Path file, String filename, String mediaType)
            throws FileNotFoundException {
        return new UploadSource(new FileBody(BodyPublishers.ofFile(file)),
                filename == null ? file.getFileName().toString() : filename, mediaType);
    }

    static UploadSource of(InputStream stream, String filename, String mediaType) {
        Objects.requireNonNull(stream, "stream");
        var used = new AtomicBoolean();
        return new UploadSource(BodyPublishers.ofInputStream(() -> {
            if (!used.compareAndSet(false, true)) {
                return null;
            }
            return new FilterInputStream(stream) {
                @Override
                public int read() throws IOException {
                    try {
                        return super.read();
                    } catch (IOException | RuntimeException failure) {
                        throw new UploadSourceException(failure);
                    }
                }

                @Override
                public int read(byte[] bytes, int offset, int length) throws IOException {
                    try {
                        return super.read(bytes, offset, length);
                    } catch (IOException | RuntimeException failure) {
                        throw new UploadSourceException(failure);
                    }
                }

                @Override
                public void close() {
                    /* Caller owns stream. */
                }
            };
        }), filename, mediaType);
    }

    // The JDK opens the file at subscription time. Identify failures from the file
    // publisher itself before the transport can obscure their origin.
    private record FileBody(BodyPublisher publisher) implements BodyPublisher {
        @Override
        public long contentLength() {
            return publisher.contentLength();
        }

        @Override
        public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
            publisher.subscribe(new Flow.Subscriber<>() {
                @Override
                public void onSubscribe(Flow.Subscription subscription) {
                    subscriber.onSubscribe(subscription);
                }

                @Override
                public void onNext(ByteBuffer bytes) {
                    subscriber.onNext(bytes);
                }

                @Override
                public void onError(Throwable failure) {
                    var cause = failure instanceof UncheckedIOException wrapped
                            ? wrapped.getCause()
                            : failure;
                    subscriber.onError(new UploadSourceException(cause));
                }

                @Override
                public void onComplete() {
                    subscriber.onComplete();
                }
            });
        }
    }

    /**
     * An upload source failed to produce data. The cause is the original read
     * failure.
     */
    public static final class UploadSourceException extends IOException {
        private UploadSourceException(Throwable cause) {
            super("Could not read upload source", cause);
        }
    }
}
