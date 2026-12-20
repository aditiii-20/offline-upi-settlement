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
 *   <li>{@code /api/v1/ops/**} - bank operations (accounts, devices, fraud, reconciliation); HTTP Basic,
 *       role OPS.</li>
 *   <li>{@code POST /api/v1/devices/{id}/vouchers} and {@code POST /api/v1/payments/sync} - checked inside the
 *       service against the device's Ed25519 signature instead of a password, so they are open here.</li>
 *   <li>Public: the server's voucher public key and the health check.</li>
 * </ul>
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
                        .requestMatchers(HttpMethod.POST, "/api/v1/payments/sync").permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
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
