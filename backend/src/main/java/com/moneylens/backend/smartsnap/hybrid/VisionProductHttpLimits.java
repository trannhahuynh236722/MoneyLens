package com.moneylens.backend.smartsnap.hybrid;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

/** Shared limits for the QA wire adapter. A short or failed body is never retried. */
final class VisionProductHttpLimits {
    static final URI PROVIDER_URI = URI.create(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent");
    static final int RESPONSE_BYTES = 64 * 1024;
    static final int REQUEST_BYTES = 384 * 1024;

    private VisionProductHttpLimits() {}

    static HttpRequest.BodyPublisher requireProviderRequest(HttpRequest request) throws IOException {
        var body = request.bodyPublisher().orElseThrow(() -> new IOException("Missing product request body"));
        if (!PROVIDER_URI.equals(request.uri()) || !"POST".equals(request.method())
                || request.timeout().isEmpty() || body.contentLength() <= 0 || body.contentLength() > REQUEST_BYTES) {
            throw new IOException("Invalid product request destination, timeout or size");
        }
        var subscribed = new java.util.concurrent.atomic.AtomicBoolean();
        return HttpRequest.BodyPublishers.fromPublisher(subscriber -> {
            if (subscribed.compareAndSet(false, true)) {
                body.subscribe(subscriber);
            } else {
                subscriber.onSubscribe(new Flow.Subscription() {
                    @Override public void request(long count) {}
                    @Override public void cancel() {}
                });
                subscriber.onError(new IOException("Product request body cannot be sent again"));
            }
        }, body.contentLength());
    }

    static HttpResponse.BodySubscriber<String> boundedBody() {
        return new HttpResponse.BodySubscriber<>() {
            private final CompletableFuture<String> result = new CompletableFuture<>();
            private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            private Flow.Subscription subscription;

            @Override public CompletableFuture<String> getBody() {
                return result;
            }

            @Override public void onSubscribe(Flow.Subscription incoming) {
                if (subscription != null) {
                    incoming.cancel();
                    return;
                }
                subscription = incoming;
                incoming.request(1);
            }

            @Override public void onNext(List<ByteBuffer> buffers) {
                if (result.isDone()) return;
                for (ByteBuffer buffer : buffers) {
                    if (buffer.remaining() > RESPONSE_BYTES - bytes.size()) {
                        subscription.cancel();
                        result.completeExceptionally(new IOException("Product response exceeds byte limit"));
                        return;
                    }
                    byte[] chunk = new byte[buffer.remaining()];
                    buffer.get(chunk);
                    bytes.writeBytes(chunk);
                }
                subscription.request(1);
            }

            @Override public void onError(Throwable error) {
                result.completeExceptionally(error);
            }

            @Override public void onComplete() {
                try {
                    result.complete(StandardCharsets.UTF_8.newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .decode(ByteBuffer.wrap(bytes.toByteArray())).toString());
                } catch (IOException error) {
                    result.completeExceptionally(error);
                }
            }
        };
    }
}
