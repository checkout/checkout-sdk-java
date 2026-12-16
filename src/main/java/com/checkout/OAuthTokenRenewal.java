package com.checkout;

import lombok.extern.slf4j.Slf4j;
import org.apache.http.client.methods.HttpPost;

import java.util.concurrent.CompletableFuture;

/**
 * One OAuth token request of {@link OAuthSdkCredentials} and the callers waiting for its result.
 */
@Slf4j
final class OAuthTokenRenewal {

    /**
     * The token, or the failure, of the request.
     */
    final CompletableFuture<OAuthAccessToken> result = new CompletableFuture<>();

    /**
     * When the renewal started, from {@link System#nanoTime()}.
     */
    final long startNanos;

    /**
     * The token request, created with the renewal so a replacing caller can always abort it. Aborted before it is
     * sent, it fails at once when executed.
     */
    final HttpPost request;

    /**
     * Creates the renewal.
     *
     * @param startNanos when it starts, from {@link System#nanoTime()}
     * @param request    its token request, not sent yet
     */
    OAuthTokenRenewal(final long startNanos, final HttpPost request) {
        this.startNanos = startNanos;
        this.request = request;
    }

    /**
     * Aborts the request of a renewal that reached the token request deadline, so it gives its connection back, then
     * logs a warning that says whether the abort succeeded. A runtime exception of the abort (for example from a
     * custom connection manager) is logged by its type only and ignored, so it does not stop the new request; anything
     * else ends the new renewal like a failed token request.
     */
    void abort() {
        try {
            request.abort();
        } catch (final RuntimeException e) {
            log.warn("OAuth token request reached its deadline and could not be aborted ({}); a new token request is sent",
                    e.getClass().getName());
            return;
        }
        log.warn("OAuth token request reached its deadline and was aborted; a new token request is sent");
    }

}
