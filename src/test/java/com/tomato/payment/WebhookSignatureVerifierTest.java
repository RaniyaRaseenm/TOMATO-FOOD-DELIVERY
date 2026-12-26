package com.tomato.payment;

import com.tomato.common.exception.UnauthorizedException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link WebhookSignatureVerifier} covering HMAC-SHA256 verification,
 * replay window enforcement, tampering, malformed headers, and fail-closed secret handling.
 */
class WebhookSignatureVerifierTest {

    private static final String SECRET = "test-webhook-secret-32-bytes-minimum!";
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");
    private static final String TS = String.valueOf(NOW.getEpochSecond());
    private static final byte[] BODY =
            "{\"eventId\":\"evt_1\",\"eventType\":\"payment.succeeded\",\"orderId\":\"00000000-0000-0000-0000-000000000001\"}".getBytes(StandardCharsets.UTF_8);

    private final WebhookSignatureVerifier verifier =
            new WebhookSignatureVerifier(SECRET, 300, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void acceptsValidSignatureWithinReplayWindowIncludingBoundary() {
        String sig = verifier.sign(TS, BODY);
        assertThat(verifier.verify("evt_1", TS, sig, BODY)).isEqualTo(NOW);

        String edgeTs = String.valueOf(NOW.minusSeconds(300).getEpochSecond());
        String edgeSig = verifier.sign(edgeTs, BODY);
        assertThat(verifier.verify("evt_2", edgeTs, edgeSig, BODY)).isEqualTo(NOW.minusSeconds(300));
    }

    @Test
    void rejectsTamperedBodyWrongSecretAndTamperedTimestamp() {
        String sig = verifier.sign(TS, BODY);

        // Single-byte whitespace change breaks HMAC
        byte[] tampered = (new String(BODY, StandardCharsets.UTF_8) + " ").getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> verifier.verify("evt_1", TS, sig, tampered))
                .isInstanceOf(UnauthorizedException.class);

        // Wrong secret
        WebhookSignatureVerifier other = new WebhookSignatureVerifier("wrong-secret", 300, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> verifier.verify("evt_1", TS, other.sign(TS, BODY), BODY))
                .isInstanceOf(UnauthorizedException.class);

        // Tampered timestamp header using old signature
        String newerTs = String.valueOf(NOW.plusSeconds(10).getEpochSecond());
        assertThatThrownBy(() -> verifier.verify("evt_1", newerTs, sig, BODY))
                .isInstanceOf(UnauthorizedException.class);
    }

    @Test
    void rejectsExpiredAndFarFutureTimestamps() {
        String oldTs = String.valueOf(NOW.minusSeconds(301).getEpochSecond());
        assertThatThrownBy(() -> verifier.verify("evt_old", oldTs, verifier.sign(oldTs, BODY), BODY))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("replay window");

        String futureTs = String.valueOf(NOW.plusSeconds(301).getEpochSecond());
        assertThatThrownBy(() -> verifier.verify("evt_fut", futureTs, verifier.sign(futureTs, BODY), BODY))
                .isInstanceOf(UnauthorizedException.class)
                .hasMessageContaining("replay window");
    }

    @Test
    void rejectsMissingHeadersMalformedSignatureEmptyBodyAndMissingSecret() {
        String validSig = verifier.sign(TS, BODY);

        assertThatThrownBy(() -> verifier.verify(null, TS, validSig, BODY)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify("  ", TS, validSig, BODY)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify("evt_1", "not-a-number", validSig, BODY)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify("evt_1", "-100", validSig, BODY)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify("evt_1", TS, "not-hex", BODY)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify("evt_1", TS, validSig.toUpperCase(), BODY)).isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> verifier.verify("evt_1", TS, validSig, new byte[0])).isInstanceOf(UnauthorizedException.class);

        // Fail closed when webhook secret is missing or blank
        WebhookSignatureVerifier unconfigured = new WebhookSignatureVerifier("   ", 300, Clock.fixed(NOW, ZoneOffset.UTC));
        assertThatThrownBy(() -> unconfigured.verify("evt_1", TS, validSig, BODY))
                .isInstanceOf(UnauthorizedException.class);
    }
}

