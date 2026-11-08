package com.omni.payment.config;

import com.omni.common.security.OmniSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, OmniSecurity omni) throws Exception {
        omni.applyDefaults(http);
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers(OmniSecurity.PUBLIC_ACTUATOR).permitAll()
                // Cổng thanh toán gọi vào: xác thực bằng chữ ký HMAC thay cho JWT
                .requestMatchers("/api/v1/webhooks/**").permitAll()
                .anyRequest().authenticated());
        return http.build();
    }
}
