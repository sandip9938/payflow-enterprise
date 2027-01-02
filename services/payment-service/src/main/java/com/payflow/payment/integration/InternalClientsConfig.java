package com.payflow.payment.integration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configures timeout-bounded {@link RestClient} beans for internal S2S communication.
 */
@Configuration
@EnableConfigurationProperties(InternalClientProperties.class)
public class InternalClientsConfig {

    @Bean("walletLedgerRestClient")
    public RestClient walletLedgerRestClient(InternalClientProperties properties) {
        return buildClient(properties.walletLedgerBaseUrl(), properties);
    }

    @Bean("identityRestClient")
    public RestClient identityRestClient(InternalClientProperties properties) {
        return buildClient(properties.identityBaseUrl(), properties);
    }

    @Bean("merchantRestClient")
    public RestClient merchantRestClient(InternalClientProperties properties) {
        return buildClient(properties.merchantBaseUrl(), properties);
    }

    private static RestClient buildClient(String baseUrl, InternalClientProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) properties.connectTimeout().toMillis());
        factory.setReadTimeout((int) properties.readTimeout().toMillis());
        String normalizedBaseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        return RestClient.builder()
                .baseUrl(normalizedBaseUrl)
                .requestFactory(factory)
                .build();
    }
}
