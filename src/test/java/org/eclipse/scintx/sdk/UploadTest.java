// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import static org.eclipse.scintx.sdk.Artifact.ContentArtifact;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UploadTest extends ClientTestSupport {
    @Test
    void filenameEscapeLimit() throws Exception {
        var body = new AtomicReference<String>();
        start(e -> {
            body.set(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(e, 202, snapshot("accepted"));
        });
        byte[] bytes = {1};
        for (int length : List.of(249, 250)) {
            assertThrows(IllegalArgumentException.class, () -> client.submissions()
                    .create(ContentArtifact.of(bytes, "a".repeat(length) + "\".bin", null)));
        }
        assertTrue(calls.isEmpty());
        client.submissions().create(ContentArtifact.of(bytes, "a".repeat(248) + "\".bin", null));
        assertEquals(List.of("POST /proxy/v1/submissions"), calls);
        assertTrue(body.get().contains("filename=\"" + "a".repeat(248) + "%22.bin\""));
    }

    @Test
    void uploadMetadata() throws Exception {
        byte[] content = {1};
        String filename = "é".repeat(127) + "a";
        String mediaType = "text/" + "a".repeat(123);
        var body = new AtomicReference<String>();
        var receipt = load(load("sdk-behavior.json").at("/polling-resume/receipt").asText());
        start(e -> {
            body.set(new String(e.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            reply(e, 202, receipt);
        });
        for (String invalid : List.of(".", "..", "dir/file", "dir\\file", "bad\tname",
                "bad\u007fname", "é".repeat(128))) {
            assertThrows(IllegalArgumentException.class,
                    () -> client.submissions().create(ContentArtifact.of(content, invalid, null)));
        }
        for (String invalid : List.of("text", "text/", "text/plain\r\n", mediaType + "a")) {
            assertThrows(IllegalArgumentException.class,
                    () -> client.submissions().create(ContentArtifact.of(content, null, invalid)));
        }
        assertTrue(calls.isEmpty());
        var job = client.submissions().create(ContentArtifact.of(content, filename, mediaType));
        assertEquals(receipt.required("id").asText(), job.id());
        assertEquals(List.of("POST /proxy/v1/submissions"), calls);
        assertTrue(body.get().contains("filename=\"" + filename + "\"\r\n"));
        assertTrue(body.get().contains("Content-Type: " + mediaType + "\r\n"));
        client.submissions().create(ContentArtifact.of(content, null, null));
        assertTrue(body.get().contains("filename=\"artifact.bin\"\r\n"));
        assertTrue(body.get().contains("Content-Type: application/octet-stream\r\n"));
    }

    @Test
    void multipartBytesFileAndBorrowedStream(@TempDir Path dir) throws Exception {
        var bodies = new ArrayList<byte[]>();
        var types = new ArrayList<String>();
        start(e -> {
            types.add(e.getRequestHeaders().getFirst("Content-Type"));
            bodies.add(e.getRequestBody().readAllBytes());
            reply(e, 202, snapshot("failed"));
        });
        byte[] bytes = {0, 13, 10, (byte) 255, 12};
        var file = dir.resolve("sample.bin");
        Files.write(file, bytes);
        var closed = new AtomicBoolean();
        var stream = new ByteArrayInputStream(bytes) {
            @Override
            public void close() {
                closed.set(true);
            }
        };
        for (var artifact : List.of(ContentArtifact.of(bytes, "sample.bin", null),
                ContentArtifact.fromFile(file), ContentArtifact.of(stream, "sample.bin", null))) {
            client.submissions().create(artifact);
        }
        for (int i = 0; i < 3; i++) {
            String boundary = types.get(i).substring("multipart/form-data; boundary=".length());
            var out = new ByteArrayOutputStream();
            out.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"content\"; filename=\"sample.bin\"\r\n"
                    + "Content-Type: application/octet-stream\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            assertArrayEquals(out.toByteArray(), bodies.get(i));
        }
        assertFalse(closed.get());
        assertThrows(IllegalArgumentException.class,
                () -> ContentArtifact.of(bytes, "bad\r\nname", null));

        // The JDK opens the file again when the request publisher is subscribed.
        var prepared = ContentArtifact.fromFile(file);
        Files.move(file, dir.resolve("moved.bin"));
        var missing = assertThrows(UploadSource.UploadSourceException.class,
                () -> client.submissions().create(prepared));
        assertTrue(missing.getCause() instanceof FileNotFoundException
                || missing.getCause() instanceof NoSuchFileException);
        assertThrows(FileNotFoundException.class, () -> ContentArtifact.fromFile(file));
    }

    @Test
    void uploadSourceFailure() throws Exception {
        start(e -> {
            e.getRequestBody().readAllBytes();
            e.close();
        });
        var failure = new IOException("caller stopped reading local data");
        var closed = new AtomicBoolean();
        var partial = new ByteArrayInputStream("partial".getBytes(StandardCharsets.UTF_8));
        var source = new InputStream() {
            @Override
            public int read() throws IOException {
                int value = partial.read();
                if (value < 0) {
                    throw failure;
                }
                return value;
            }

            @Override
            public void close() {
                closed.set(true);
            }
        };
        var input = ContentArtifact.of(source, "file.bin", null);
        var error = assertThrows(UploadSource.UploadSourceException.class,
                () -> client.submissions().create(input));
        assertFalse(GatewayException.class.isAssignableFrom(error.getClass()));
        assertSame(failure, error.getCause());
        assertEquals(0, partial.available());
        assertFalse(closed.get());

        var healthy = ContentArtifact.of(new ByteArrayInputStream(new byte[]{1}), "file.bin", null);
        assertThrows(AmbiguousSubmissionException.class,
                () -> client.submissions().create(healthy));
    }
}
