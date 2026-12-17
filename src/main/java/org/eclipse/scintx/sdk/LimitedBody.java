// Copyright (c) 2026 Contributors to the Eclipse Foundation
// SPDX-License-Identifier: EPL-2.0
package org.eclipse.scintx.sdk;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.ResponseInfo;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow.Subscription;

/**
 * Enforce limits as bytes arrive, including responses without a Content-Length.
 */
final class LimitedBody implements BodySubscriber<byte[]> {
    private final CompletableFuture<byte[]> result = new CompletableFuture<>();
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private final boolean success;
    private final int limit;
    private Subscription subscription;

    LimitedBody(ResponseInfo response) {
        success = response.statusCode() >= 200 && response.statusCode() < 300;
        limit = success ? Constants.MAX_RESPONSE_BYTES : Constants.MAX_PROBLEM_BYTES;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
        return result;
    }

    @Override
    public void onSubscribe(Subscription incoming) {
        subscription = incoming;
        incoming.request(1);
    }

    @Override
    public void onNext(List<ByteBuffer> chunks) {
        if (result.isDone()) {
            return;
        }
        for (var chunk : chunks) {
            if (chunk.remaining() > limit - body.size()) {
                if (success) {
                    result.completeExceptionally(new ProtocolException(
                            "Gateway response exceeds " + limit / (1024 * 1024) + " MiB"));
                } else {
                    // Retain the HTTP status and headers, never a truncated JSON problem.
                    result.complete(new byte[0]);
                }
                subscription.cancel();
                return;
            }
            byte[] bytes = new byte[chunk.remaining()];
            chunk.get(bytes);
            body.writeBytes(bytes);
        }
        subscription.request(1);
    }

    @Override
    public void onError(Throwable error) {
        result.completeExceptionally(error);
    }

    @Override
    public void onComplete() {
        result.complete(body.toByteArray());
    }
}
