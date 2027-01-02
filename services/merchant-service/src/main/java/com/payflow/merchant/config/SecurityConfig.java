package com.payflow.merchant.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.payflow.merchant.security.JwtAuthenticationFilter;
import com.payflow.merchant.security.JwtTokenVerifier;
import com.payflow.merchant.security.MerchantApiKeyAuthenticationFilter;
import com.payflow.merchant.security.ProblemDetailAccessDeniedHandler;
import com.payflow.merchant.security.ProblemDetailAuthenticationEntryPoint;
import com.payflow.merchant.service.MerchantApiKeyService;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            MerchantApiKeyService apiKeyService,
            JwtTokenVerifier jwtTokenVerifier,
            ObjectMapper objectMapper,
            Clock clock,
            ProblemDetailAuthenticationEntryPoint entryPoint,
            ProblemDetailAccessDeniedHandler accessDeniedHandler
    ) throws Exception {
        MerchantApiKeyAuthenticationFilter apiKeyFilter =
                new MerchantApiKeyAuthenticationFilter(apiKeyService, objectMapper, clock);
        JwtAuthenticationFilter jwtFilter =
                new JwtAuthenticationFilter(jwtTokenVerifier, objectMapper, clock);

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll()
                        .requestMatchers("/internal/**").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(apiKeyFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(jwtFilter, MerchantApiKeyAuthenticationFilter.class)
                .build();
    }
}
