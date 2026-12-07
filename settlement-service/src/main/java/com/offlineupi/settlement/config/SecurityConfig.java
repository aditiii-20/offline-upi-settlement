package com.offlineupi.settlement.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Three trust zones:
 * <ul>
 *   <li>{@code /api/v1/ops/**} - bank operations (accounts, devices, keys, fraud); HTTP Basic, role OPS.</li>
 *   <li>{@code POST /api/v1/devices/{id}/vouchers} - authenticated in the service by the device's Ed25519
 *       signature, not by a password, so it is open at the filter level.</li>
 *   <li>Public: server public keys, health and metrics.</li>
 * </ul>
 * Packet ingestion does not come through HTTP at all; it arrives over Kafka from the bridge gateway.
 */
@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/ops/**").hasRole("OPS")
                        .requestMatchers(HttpMethod.GET, "/api/v1/keys").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/devices/*/vouchers").permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(OfflineUpiProperties properties, PasswordEncoder encoder) {
        OfflineUpiProperties.Security security = properties.security();
        return new InMemoryUserDetailsManager(User.withUsername(security.opsUsername())
                .password(encoder.encode(security.opsPassword()))
                .roles("OPS")
                .build());
    }
}
