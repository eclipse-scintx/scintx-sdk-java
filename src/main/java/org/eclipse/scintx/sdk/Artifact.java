// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The artifact identity observed by the gateway. All strings retain their wire
 * spelling.
 */
public record Artifact(JsonNode wire) {
    private static final Pattern PURL = Pattern.compile("(?i)pkg:/*[a-z][a-z0-9.-]*/.+");
    private static final Pattern HEX = Pattern.compile("[a-fA-F0-9]+");

    /**
     * An observed digest retains the gateway's spelling, including future
     * algorithms.
     */
    public record Digest(String algorithm, String value) {
    }

    public sealed interface ArtifactInput permits PurlArtifact, DigestArtifact, ContentArtifact {
    }

    public record PurlArtifact(String purl) implements ArtifactInput {
        public PurlArtifact {
            if (purl == null || purl.isBlank()) {
                throw new IllegalArgumentException("A PURL is required");
            }
        }
    }

    public record DigestArtifact(Digest digest) implements ArtifactInput {
        public DigestArtifact(String algorithm, String value) {
            this(new Digest(algorithm, value));
        }

        public DigestArtifact {
            if (digest == null || digest.algorithm() == null) {
                throw new IllegalArgumentException("A digest algorithm is required");
            }
            int digits = switch (digest.algorithm()) {
                case "sha256" -> Constants.SHA256_HEX_LENGTH;
                case "sha384" -> Constants.SHA384_HEX_LENGTH;
                case "sha512" -> Constants.SHA512_HEX_LENGTH;
                default -> throw new IllegalArgumentException("Unsupported digest algorithm");
            };
            String value = digest.value();
            if (value == null || value.length() != digits || !value.matches("[0-9a-fA-F]+")) {
                throw new IllegalArgumentException(
                        "Invalid digest value for " + digest.algorithm());
            }
        }

        /**
         * Parse a bare or algorithm-prefixed ({@code sha256:...}) SHA-256, SHA-384 or
         * SHA-512 hex digest.
         */
        public static DigestArtifact fromHex(String text) {
            String v = Objects.requireNonNull(text, "digest").strip()
                    .toLowerCase(java.util.Locale.ROOT);
            int colon = v.lastIndexOf(':');
            String digits = colon < 0 ? v : v.substring(colon + 1);
            String algorithm = switch (digits.length()) {
                case Constants.SHA256_HEX_LENGTH -> "sha256";
                case Constants.SHA384_HEX_LENGTH -> "sha384";
                case Constants.SHA512_HEX_LENGTH -> "sha512";
                default -> throw new IllegalArgumentException(
                        "Expected a SHA-256, SHA-384 or SHA-512 hexadecimal digest");
            };
            if (colon >= 0 && !v.substring(0, colon).equals(algorithm)) {
                throw new IllegalArgumentException("Digest prefix does not match its length");
            }
            return new DigestArtifact(algorithm, digits);
        }
    }

    /**
     * The SDK closes files it opens. The caller keeps ownership of supplied
     * streams.
     */
    public static final class ContentArtifact implements ArtifactInput {
        final UploadSource source;

        private ContentArtifact(UploadSource source) {
            this.source = source;
        }

        public static ContentArtifact of(byte[] bytes, String filename, String mediaType) {
            return new ContentArtifact(UploadSource.of(bytes, filename, mediaType));
        }

        public static ContentArtifact of(InputStream stream, String filename, String mediaType) {
            return new ContentArtifact(UploadSource.of(stream, filename, mediaType));
        }

        public static ContentArtifact fromFile(Path file) throws FileNotFoundException {
            return fromFile(file, null, null);
        }

        public static ContentArtifact fromFile(Path file, String filename, String mediaType)
                throws FileNotFoundException {
            return new ContentArtifact(UploadSource.of(file, filename, mediaType));
        }
    }

    public record ContentMetadata(String sha256, long sizeBytes, String filename,
            String mediaType) {
    }

    public String purl() {
        return wire.path("purl").textValue();
    }

    public String submittedPurl() {
        return wire.path("submittedPurl").textValue();
    }

    public Optional<Digest> digest() {
        var digest = wire.path("digest");
        return digest.isObject()
                ? Optional.of(new Digest(digest.path("algorithm").textValue(),
                        digest.path("value").textValue()))
                : Optional.empty();
    }

    /**
     * @throws ArithmeticException
     *             if the wire size does not fit in a long
     */
    public Optional<ContentMetadata> contentMeta() {
        var content = wire.path("contentMeta");
        return content.isObject()
                ? Optional.of(new ContentMetadata(content.path("sha256").textValue(),
                        content.path("sizeBytes").bigIntegerValue().longValueExact(),
                        content.path("filename").textValue(),
                        content.path("mediaType").textValue()))
                : Optional.empty();
    }

    static byte[] encode(ArtifactInput artifact) throws IOException {
        var envelope = JsonNodeFactory.instance.objectNode();
        var value = envelope.putObject("artifact");
        if (artifact instanceof PurlArtifact purl) {
            value.put("purl", purl.purl());
        } else if (artifact instanceof DigestArtifact input) {
            var digest = input.digest();
            value.putObject("digest").put("algorithm", digest.algorithm()).put("value",
                    digest.value());
        }
        return GatewayJson.encode(envelope);
    }

    static void validate(GeneratedModels.Artifact artifact) throws ProtocolException {
        int choices = (artifact.purl == null ? 0 : 1) + (artifact.digest == null ? 0 : 1)
                + (artifact.contentMeta == null ? 0 : 1);
        if (choices != 1 || artifact.submittedPurl != null && artifact.purl == null) {
            throw new ProtocolException("Expected exactly one artifact representation");
        }
        if (artifact.purl != null && !PURL.matcher(artifact.purl).matches()) {
            throw new ProtocolException("Invalid artifact PURL");
        }
        if (artifact.digest != null) {
            var digest = artifact.digest;
            if (digest.algorithm.isBlank()) {
                throw new ProtocolException("Missing or invalid text field algorithm");
            }
            int length = switch (digest.algorithm) {
                case "sha256" -> Constants.SHA256_HEX_LENGTH;
                case "sha384" -> Constants.SHA384_HEX_LENGTH;
                case "sha512" -> Constants.SHA512_HEX_LENGTH;
                default -> digest.value.length();
            };
            if (digest.value.length() != length || !HEX.matcher(digest.value).matches()) {
                throw new ProtocolException("Invalid artifact digest");
            }
        }
        if (artifact.contentMeta != null) {
            var content = artifact.contentMeta;
            if (content.sizeBytes.signum() <= 0
                    || content.sha256.length() != Constants.SHA256_HEX_LENGTH
                    || !HEX.matcher(content.sha256).matches()) {
                throw new ProtocolException("Invalid artifact content metadata");
            }
        }
    }
}
