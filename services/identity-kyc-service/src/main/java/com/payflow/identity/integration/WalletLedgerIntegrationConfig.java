package com.payflow.identity.integration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Configures the timeout-bounded {@link RestClient} for communicating with {@code wallet-ledger-service}.
 */
@Configuration
@EnableConfigurationProperties(WalletLedgerClientProperties.class)
public class WalletLedgerIntegrationConfig {

    @Bean("walletLedgerRestClient")
    public RestClient walletLedgerRestClient(
            RestClient.Builder builder,
            WalletLedgerClientProperties properties
    ) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.connectTimeout());
        requestFactory.setReadTimeout(properties.readTimeout());
        return builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
    }
}
