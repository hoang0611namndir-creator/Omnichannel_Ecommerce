package com.omni.identity.config;

import com.omni.common.autoconfig.OmniSecurityAutoConfiguration;
import com.omni.common.security.JwtProperties;
import com.omni.common.security.OmniSecurity;
import com.omni.common.security.Roles;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, OmniSecurity omni) throws Exception {
        omni.applyDefaults(http);
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers(OmniSecurity.PUBLIC_ACTUATOR).permitAll()
                .requestMatchers(HttpMethod.POST,
                        "/api/v1/auth/register", "/api/v1/auth/login",
                        "/api/v1/auth/refresh", "/api/v1/auth/logout",
                        "/api/v1/auth/forgot-password", "/api/v1/auth/reset-password").permitAll()
                .requestMatchers("/api/v1/users/me", "/api/v1/users/me/**").authenticated()
                .requestMatchers("/api/v1/users/**").hasRole(Roles.ADMIN)
                .anyRequest().authenticated());
        return http.build();
    }

    /** NFR-SEC-002: BCrypt cost 10 (khớp hash admin seed `$2b$10$...`). */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10);
    }

    /** Ký access token HS256 bằng cùng secret mà các service/Gateway dùng để kiểm tra. */
    @Bean
    JwtEncoder jwtEncoder(JwtProperties props) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(OmniSecurityAutoConfiguration.secretKey(props)));
    }
}
