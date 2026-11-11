package com.omni.payment.config;

import com.omni.common.security.OmniSecurity;
import com.omni.common.security.Roles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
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
                // Danh sách mọi giao dịch: chỉ tài chính / admin
                .requestMatchers(HttpMethod.GET, "/api/v1/payments").hasAnyRole(Roles.FINANCE_STAFF, Roles.ADMIN)
                .requestMatchers(HttpMethod.POST, "/api/v1/payments/*/refunds").hasAnyRole(Roles.FINANCE_STAFF, Roles.ADMIN)
                .requestMatchers("/api/v1/payments/ops/**").hasAnyRole(Roles.FINANCE_STAFF, Roles.ADMIN)
                .anyRequest().authenticated());
        return http.build();
    }
}
