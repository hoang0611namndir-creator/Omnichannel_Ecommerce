package com.omni.order.config;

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
                .anyRequest().authenticated());
        return http.build();
    }
}
