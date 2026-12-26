package com.tomato.payment;

import com.tomato.common.exception.UnauthorizedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Verifies incoming payment webhook authenticity and freshness using HMAC-SHA256.
 *
 * <p>Signed message format: {@code <timestampHeader>.<exactRawBodyBytes>}.
 * Uses constant-time comparison ({@link MessageDigest#isEqual(byte[], byte[])}), enforces
 * a configurable timestamp replay window, and fails closed when the webhook secret is missing.
 * Never logs secrets, signatures, or raw request payloads.
 */
@Component
public class WebhookSignatureVerifier {

    private static final Logger log = LoggerFactory.getLogger(WebhookSignatureVerifier.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Pattern EPOCH_SECONDS_PATTERN = Pattern.compile("\\d{1,19}");
    private static final Pattern HEX_SHA256_PATTERN = Pattern.compile("[0-9a-f]{64}");
    private static final HexFormat HEX = HexFormat.of();

    private final String webhookSecret;
    private final long maxAgeSeconds;
    private final Clock clock;

    @Autowired
    public WebhookSignatureVerifier(
            @Value("${tomato.payment.webhook-secret:}") String webhookSecret,
            @Value("${tomato.payment.webhook-max-age-seconds:300}") long maxAgeSeconds) {
        this(webhookSecret, maxAgeSeconds, Clock.systemUTC());
    }

    WebhookSignatureVerifier(String webhookSecret, long maxAgeSeconds, Clock clock) {
        this.webhookSecret = webhookSecret;
        this.maxAgeSeconds = Math.max(maxAgeSeconds, 1);
        this.clock = clock;
    }

    /**
     * Validates webhook headers, timestamp replay window, and constant-time HMAC-SHA256 signature.
     *
     * @return the verified payload timestamp as an {@link Instant}.
     * @throws UnauthorizedException if secret is missing, headers are invalid, timestamp is stale/future,
     *                               or the signature does not match.
     */
    public Instant verify(
            String eventIdHeader,
            String timestampHeader,
            String signatureHeader,
            byte[] rawBody) {
        if (webhookSecret == null || webhookSecret.isBlank()) {
            log.error("Payment webhook rejected: webhook secret is not configured");
            throw new UnauthorizedException("Webhook signature verification is not configured");
        }
        if (eventIdHeader == null || eventIdHeader.isBlank()
                || eventIdHeader.length() > 255) {
            log.warn("Payment webhook rejected: missing or invalid X-Webhook-Event-Id header");
            throw new UnauthorizedException("Missing or invalid X-Webhook-Event-Id header");
        }
        if (timestampHeader == null || !EPOCH_SECONDS_PATTERN.matcher(timestampHeader).matches()) {
            log.warn("Payment webhook rejected: missing or invalid X-Webhook-Timestamp header");
            throw new UnauthorizedException("Missing or invalid X-Webhook-Timestamp header");
        }
        if (signatureHeader == null || !HEX_SHA256_PATTERN.matcher(signatureHeader).matches()) {
            log.warn("Payment webhook rejected: missing or malformed X-Webhook-Signature header");
            throw new UnauthorizedException("Missing or invalid X-Webhook-Signature header");
        }
        if (rawBody == null || rawBody.length == 0) {
            log.warn("Payment webhook rejected: empty request body");
            throw new UnauthorizedException("Webhook request body is required");
        }

        long timestampSeconds;
        try {
            timestampSeconds = Long.parseLong(timestampHeader);
        } catch (NumberFormatException ex) {
            log.warn("Payment webhook rejected: X-Webhook-Timestamp out of range");
            throw new UnauthorizedException("Invalid X-Webhook-Timestamp header");
        }

        long nowSeconds = clock.instant().getEpochSecond();
        long ageSeconds;
        try {
            ageSeconds = Math.abs(Math.subtractExact(nowSeconds, timestampSeconds));
        } catch (ArithmeticException ex) {
            log.warn("Payment webhook rejected: timestamp arithmetic overflow");
            throw new UnauthorizedException("Webhook timestamp is outside the allowed replay window");
        }
        if (ageSeconds > maxAgeSeconds) {
            log.warn("Payment webhook rejected: timestamp outside replay window (ageSeconds={}, maxAgeSeconds={})",
                    ageSeconds, maxAgeSeconds);
            throw new UnauthorizedException("Webhook timestamp is outside the allowed replay window");
        }

        byte[] expectedMac = computeHmacSha256(timestampHeader, rawBody);
        byte[] providedMac = HEX.parseHex(signatureHeader);

        if (!MessageDigest.isEqual(expectedMac, providedMac)) {
            log.warn("Payment webhook rejected: invalid HMAC-SHA256 signature");
            throw new UnauthorizedException("Invalid webhook signature");
        }

        return Instant.ofEpochSecond(timestampSeconds);
    }

    /**
     * Computes lowercase hex HMAC-SHA256 over {@code timestamp + "." + rawBody} (UTF-8).
     */
    public String sign(String timestampHeader, byte[] rawBody) {
        return HEX.formatHex(computeHmacSha256(timestampHeader, rawBody));
    }

    private byte[] computeHmacSha256(String timestampHeader, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            SecretKeySpec keySpec = new SecretKeySpec(
                    webhookSecret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM);
            mac.init(keySpec);
            mac.update(timestampHeader.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(rawBody);
            return mac.doFinal();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed computing HMAC-SHA256", ex);
        }
    }
}

