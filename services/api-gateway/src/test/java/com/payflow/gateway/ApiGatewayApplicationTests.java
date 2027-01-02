package com.payflow.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiGatewayApplicationTests {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private RouteLocator routeLocator;

    @Test
    void contextLoadsAndRegistersAllServiceRoutes() {
        var routeIds = routeLocator.getRoutes()
                .map(route -> route.getId())
                .collectList()
                .block();

        assertThat(routeIds).contains(
                "identity-kyc-auth",
                "identity-kyc-kyc",
                "wallet-ledger-accounts",
                "payment-core",
                "merchant-platform",
                "ops-risk-audit"
        );
    }

    @Test
    void reconciliationRoutePointsToWalletLedgerServiceNotPaymentService() {
        var routesById = routeLocator.getRoutes()
                .collectMap(route -> route.getId(), route -> route)
                .block();

        assertThat(routesById).isNotNull();
        var walletRoute = routesById.get("wallet-ledger-accounts");
        var opsRoute = routesById.get("ops-risk-audit");

        assertThat(walletRoute.getUri().toString()).contains(":8082");
        assertThat(walletRoute.getPredicate().toString()).contains("/api/v1/admin/reconciliation/**");
        assertThat(opsRoute.getUri().toString()).contains(":8083");
        assertThat(opsRoute.getPredicate().toString()).doesNotContain("/api/v1/admin/reconciliation/**");
    }

    @Test
    void actuatorHealthReturnsUp() {
        webTestClient.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void actuatorReadinessReturnsUp() {
        webTestClient.get()
                .uri("/actuator/health/readiness")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP");
    }

    @Test
    void corsPreflightAllowsBareLocalhostOrigin() {
        webTestClient.options()
                .uri("/api/v1/auth/login")
                .header("Origin", "http://localhost")
                .header("Access-Control-Request-Method", "POST")
                .exchange()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost")
                .expectHeader().valueEquals("Access-Control-Allow-Credentials", "true");
    }
}
