package com.omni.catalog.config;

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
                // Quản trị — đặt TRƯỚC quy tắc GET công khai để GET /admin/** không bị lộ
                .requestMatchers("/api/v1/catalog/admin/**").hasAnyRole(Roles.CATALOG_STAFF, Roles.ADMIN)
                // Khách vãng lai được xem danh mục, thương hiệu, sản phẩm
                .requestMatchers(HttpMethod.GET, "/api/v1/catalog/**").permitAll()
                .anyRequest().authenticated());
        return http.build();
    }
}
