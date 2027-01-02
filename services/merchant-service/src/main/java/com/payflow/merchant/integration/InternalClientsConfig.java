package com.payflow.merchant.integration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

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

    @Bean("paymentRestClient")
    public RestClient paymentRestClient(InternalClientProperties properties) {
        return buildClient(properties.paymentBaseUrl(), properties);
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
