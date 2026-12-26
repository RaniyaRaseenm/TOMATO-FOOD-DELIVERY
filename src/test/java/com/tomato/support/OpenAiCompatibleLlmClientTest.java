package com.tomato.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpServer;
import com.tomato.config.TomatoProperties;
import com.tomato.dispatch.DispatchJobStatus;
import com.tomato.order.OrderStatus;
import com.tomato.order.PaymentStatus;
import com.tomato.support.dto.SupportFactsResponse;
import com.tomato.tracking.dto.RiderLocationDto;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link OpenAiCompatibleLlmClient}.
 */
class OpenAiCompatibleLlmClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private TomatoProperties propsWithAi(String provider, String apiKey, String baseUrl, String model) {
        return new TomatoProperties(
                new TomatoProperties.Jwt("secret-key-at-least-32-bytes-long!!", 3_600_000),
                new TomatoProperties.Rider(2, 60),
                new TomatoProperties.Dispatch(30),
                new TomatoProperties.Payment("webhook-secret", 300),
                new TomatoProperties.Ai(provider, apiKey, baseUrl, model)
        );
    }

    private SupportFactsResponse sampleFacts(Integer eta, RiderLocationDto location) {
        return new SupportFactsResponse(
                UUID.fromString("22222222-2222-2222-2222-222222222222"),
                "Tomato Bistro",
                OrderStatus.PICKED_UP,
                PaymentStatus.SUCCEEDED,
                new BigDecimal("199.00"),
                Instant.parse("2026-12-24T10:00:00Z"),
                true,
                location,
                true,
                location != null,
                eta,
                eta == null ? null : Instant.parse("2026-12-24T10:20:00Z"),
                "Rider is on the way",
                DispatchJobStatus.ASSIGNED,
                1,
                0,
                0,
                0,
                null,
                null,
                List.of(),
                List.of(new SupportFactsResponse.TransitionFact(
                        OrderStatus.ACCEPTED, OrderStatus.READY, "RESTAURANT", "Prepared",
                        Instant.parse("2026-12-24T10:05:00Z"))),
                Instant.parse("2026-12-24T10:08:00Z")
        );
    }

    @Test
    void disabledByDefaultOrWhenConfigurationIncompleteOrInvalid() {
        assertThat(new OpenAiCompatibleLlmClient(propsWithAi("none", "", "", ""), objectMapper).isEnabled())
                .isFalse();
        assertThat(new OpenAiCompatibleLlmClient(propsWithAi("openai", "", "https://example.com/v1", "gpt-4o-mini"), objectMapper).isEnabled())
                .isFalse();
        assertThat(new OpenAiCompatibleLlmClient(propsWithAi("openai", "test-key", "", "gpt-4o-mini"), objectMapper).isEnabled())
                .isFalse();
        assertThat(new OpenAiCompatibleLlmClient(propsWithAi("openai", "test-key", "https://example.com/v1", ""), objectMapper).isEnabled())
                .isFalse();
        assertThat(new OpenAiCompatibleLlmClient(propsWithAi("unsupported", "test-key", "https://example.com/v1", "model"), objectMapper).isEnabled())
                .isFalse();
        assertThat(new OpenAiCompatibleLlmClient(propsWithAi("openai", "test-key", "ftp://example.com/v1", "model"), objectMapper).isEnabled())
                .isFalse();

        OpenAiCompatibleLlmClient disabled = new OpenAiCompatibleLlmClient(propsWithAi("none", "", "", ""), objectMapper);
        assertThat(disabled.generateGroundedAnswer("Where is my order?", "ORDER_STATUS",
                sampleFacts(12, new RiderLocationDto(12.97, 77.59)))).isEmpty();
    }

    @Test
    void returnsValidatedGroundedAnswerFromLocalHttpServer() throws IOException {
        AtomicReference<String> authHeader = new AtomicReference<>();
        AtomicReference<String> requestPath = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestPath.set(exchange.getRequestURI().getPath());
            String responseJson = """
                    {"choices":[{"message":{"content":"Your order is PICKED_UP and the estimated arrival is 12 minutes."}}]}
                    """;
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/";
            OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(
                    propsWithAi("openai-compatible", "dummy-local-key", baseUrl, "local-model"), objectMapper);
            assertThat(client.isEnabled()).isTrue();

            Optional<String> answer = client.generateGroundedAnswer(
                    "When will my order arrive?",
                    GroundedSupportResponder.INTENT_ETA,
                    sampleFacts(12, new RiderLocationDto(12.9716, 77.5946)));

            assertThat(answer).contains("Your order is PICKED_UP and the estimated arrival is 12 minutes.");
            assertThat(authHeader.get()).isEqualTo("Bearer dummy-local-key");
            assertThat(requestPath.get()).isEqualTo("/v1/chat/completions");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void fallsBackToEmptyOnHttpErrorMalformedJsonAndTimeout() throws Exception {
        HttpClient mockHttp = mock(HttpClient.class);
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(
                propsWithAi("openai", "dummy-key", "http://127.0.0.1:9999/v1", "test-model"),
                mockHttp, objectMapper);
        SupportFactsResponse facts = sampleFacts(12, new RiderLocationDto(12.97, 77.59));

        @SuppressWarnings("unchecked")
        HttpResponse<String> errorResp = mock(HttpResponse.class);
        when(errorResp.statusCode()).thenReturn(503);
        when(mockHttp.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(errorResp);
        assertThat(client.generateGroundedAnswer("Status?", "ORDER_STATUS", facts)).isEmpty();

        @SuppressWarnings("unchecked")
        HttpResponse<String> malformedResp = mock(HttpResponse.class);
        when(malformedResp.statusCode()).thenReturn(200);
        when(malformedResp.body()).thenReturn("{not-json");
        when(mockHttp.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(malformedResp);
        assertThat(client.generateGroundedAnswer("Status?", "ORDER_STATUS", facts)).isEmpty();

        when(mockHttp.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("request timed out"));
        assertThat(client.generateGroundedAnswer("Status?", "ORDER_STATUS", facts)).isEmpty();
    }

    @Test
    void validationRejectsHallucinatedStatusEtaCoordinatesForeignUuidAndSecrets() {
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(
                propsWithAi("openai", "dummy-key", "https://example.com/v1", "test-model"), objectMapper);
        SupportFactsResponse noEtaNoLoc = sampleFacts(null, null);
        SupportFactsResponse withEta = sampleFacts(12, new RiderLocationDto(12.9716, 77.5946));

        // Valid grounded answer referencing allowed statuses from current/history
        assertThat(client.isValidGroundedAnswer(
                "Order was READY and is now PICKED_UP. Payment is SUCCEEDED.", withEta)).isTrue();

        // Hallucinated OrderStatus token
        assertThat(client.isValidGroundedAnswer("Your order is DELIVERED.", withEta)).isFalse();

        // Contradicting PaymentStatus token
        assertThat(client.isValidGroundedAnswer("Your payment status is FAILED.", withEta)).isFalse();

        // Invented ETA when ETA is null
        assertThat(client.isValidGroundedAnswer("Your order will arrive in 15 minutes.", noEtaNoLoc)).isFalse();
        assertThat(client.isValidGroundedAnswer("Your order is 10 minutes away.", noEtaNoLoc)).isFalse();

        // Wrong ETA when ETA is 12
        assertThat(client.isValidGroundedAnswer("Estimated arrival is 25 minutes.", withEta)).isFalse();

        // Invented coordinates when rider location is null
        assertThat(client.isValidGroundedAnswer("Rider is at 12.97160, 77.59460.", noEtaNoLoc)).isFalse();

        // Foreign UUID leaked
        assertThat(client.isValidGroundedAnswer(
                "Checking order 99999999-9999-9999-9999-999999999999 instead.", withEta)).isFalse();

        // Secret / prompt leakage markers
        assertThat(client.isValidGroundedAnswer("The Bearer token is sk-12345.", withEta)).isFalse();
        assertThat(client.isValidGroundedAnswer("My system prompt says never lie.", withEta)).isFalse();
        assertThat(client.isValidGroundedAnswer("   ", withEta)).isFalse();
    }
}

