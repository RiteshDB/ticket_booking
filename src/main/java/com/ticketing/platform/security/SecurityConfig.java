package com.ticketing.platform.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.Customizer;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .csrf(csrf -> csrf.ignoringRequestMatchers(
                        "/api/v1/auth/register", "/api/v1/auth/login",
                        "/api/v1/auth/refresh", "/api/v1/auth/logout",
                        "/api/v1/venues", "/api/v1/venues/*/screens",
                        "/api/v1/events", "/api/v1/venues/*/screens/*/shows",
                        "/api/v1/venues/*/screens/*/shows/*/seats",
                        "/api/v1/shows/*/holds", "/api/v1/holds/*/booking",
                        "/api/v1/holds/*/payments", "/api/v1/payments/*/cancellation",
                        "/api/v1/bookings/*/cancellation", "/api/v1/holds/*",
                        "/api/v1/webhooks/payments"))
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register",
                                "/api/v1/auth/login", "/api/v1/auth/refresh",
                                "/api/v1/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health",
                                "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/discovery/shows").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/users/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/venues",
                                "/api/v1/venues/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/venues").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/venues/*/screens",
                                "/api/v1/venues/*/screens/*").permitAll()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/venues/*/screens").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/events",
                                "/api/v1/events/*", "/api/v1/venues/*/screens/*/shows",
                                "/api/v1/venues/*/screens/*/shows/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/events",
                                "/api/v1/venues/*/screens/*/shows").authenticated()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/venues/*/screens/*/shows/*/seats").permitAll()
                        .requestMatchers(HttpMethod.PUT,
                                "/api/v1/venues/*/screens/*/shows/*/seats").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/organizer/summary",
                                "/api/v1/organizer/shows").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/shows/*/holds").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/holds/*").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/holds/*").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/holds/*/booking").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/bookings","/api/v1/bookings/*").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/bookings/*/cancellation").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/holds/*/payments").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/payments/*").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/payments/*/cancellation").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/webhooks/payments").permitAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth.jwt(Customizer.withDefaults()))
                .build();
    }
}

