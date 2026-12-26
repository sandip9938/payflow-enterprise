package com.payflow.gateway.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

class CorrelationIdGlobalFilterTest {

    private final CorrelationIdGlobalFilter filter = new CorrelationIdGlobalFilter();

    @Test
    void forwardsAndEchoesValidIncomingCorrelationId() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/auth/me")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, "  gw-req_123.abc  ")
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicReference<String> forwarded = new AtomicReference<>();

        GatewayFilterChain chain = mutated -> {
            forwarded.set(mutated.getRequest().getHeaders()
                    .getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER));
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get()).isEqualTo("gw-req_123.abc");
        assertThat(exchange.getResponse().getHeaders()
                .getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isEqualTo("gw-req_123.abc");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "bad\r\nInjected: true", "has spaces", "bad<script>"})
    void replacesBlankOrUnsafeHeaderWithGeneratedUuid(String unsafe) {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/v1/auth/login")
                .header(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER, unsafe)
                .build();
        MockServerWebExchange exchange = MockServerWebExchange.from(request);
        AtomicReference<String> forwarded = new AtomicReference<>();

        GatewayFilterChain chain = mutated -> {
            forwarded.set(mutated.getRequest().getHeaders()
                    .getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER));
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(forwarded.get()).isNotEqualTo(unsafe);
        assertThat(UUID.fromString(forwarded.get())).isNotNull();
        assertThat(exchange.getResponse().getHeaders()
                .getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isEqualTo(forwarded.get());
    }

    @Test
    void generatesUuidWhenHeaderMissing() {
        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/v1/payments").build());
        AtomicReference<String> forwarded = new AtomicReference<>();

        GatewayFilterChain chain = mutated -> {
            forwarded.set(mutated.getRequest().getHeaders()
                    .getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER));
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertThat(UUID.fromString(forwarded.get())).isNotNull();
        assertThat(exchange.getResponse().getHeaders()
                .getFirst(CorrelationIdGlobalFilter.CORRELATION_ID_HEADER)).isEqualTo(forwarded.get());
    }
}
