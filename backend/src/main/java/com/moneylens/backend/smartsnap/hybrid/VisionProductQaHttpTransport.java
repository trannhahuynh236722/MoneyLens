package com.moneylens.backend.smartsnap.hybrid;

import java.io.IOException;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Executes the exact prepared body against one backend-configured IPv4 loopback endpoint. */
final class VisionProductQaHttpTransport implements VisionProductLivePreparation.Transport {
    private final URI destination;
    private final HttpClient http = HttpClient.newBuilder()
            .proxy(ProxySelector.of(null))
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    VisionProductQaHttpTransport(int loopbackPort) {
        if (loopbackPort < 1 || loopbackPort > 65535) throw new IllegalArgumentException("Invalid QA provider port");
        destination = URI.create("http://127.0.0.1:" + loopbackPort + "/vision-product");
    }

    @Override
    public VisionProductLivePreparation.Reply sendOnce(HttpRequest prepared) throws IOException, InterruptedException {
        var body = VisionProductHttpLimits.requireProviderRequest(prepared);
        var timeout = prepared.timeout().orElseThrow();
        var request = HttpRequest.newBuilder(destination).timeout(timeout)
                .header("Content-Type", "application/json").POST(body).build();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException("QA analysis cancelled");
        var response = http.sendAsync(request, ignored -> VisionProductHttpLimits.boundedBody());
        try {
            var reply = response.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return new VisionProductLivePreparation.Reply(reply.statusCode(), reply.body());
        } catch (TimeoutException error) {
            throw new HttpTimeoutException("QA provider response timed out");
        } catch (ExecutionException error) {
            if (error.getCause() instanceof IOException io) throw io;
            throw new IOException("QA provider transport failed", error.getCause());
        } finally {
            if (!response.isDone()) response.cancel(true);
        }
    }
}
