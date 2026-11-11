package com.omni.order.config;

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
                // Khách vãng lai xem được còn hàng hay không
                .requestMatchers(HttpMethod.GET, "/api/v1/inventory/availability").permitAll()
                .requestMatchers("/api/v1/inventory/**").hasAnyRole(Roles.INVENTORY_STAFF, Roles.ADMIN)
                .requestMatchers("/api/v1/orders/manage", "/api/v1/orders/*/ship", "/api/v1/orders/*/complete",
                        "/api/v1/orders/ops/**")
                .hasAnyRole(Roles.ORDER_STAFF, Roles.ADMIN)
                // Giỏ hàng, đặt/xem/hủy đơn: mọi người dùng đã đăng nhập
                .anyRequest().authenticated());
        return http.build();
    }
}
