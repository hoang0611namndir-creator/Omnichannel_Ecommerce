package com.omni.common.security;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/**
 * Cấu hình bảo mật chung cho mọi service: stateless, tắt CSRF, xác thực bằng JWT (Bearer),
 * lỗi 401/403 theo format chung. Service chỉ còn khai báo quy tắc phân quyền của mình:
 * <pre>
 * &#64;Bean
 * SecurityFilterChain filterChain(HttpSecurity http, OmniSecurity omni) throws Exception {
 *     omni.applyDefaults(http);
 *     http.authorizeHttpRequests(auth -> auth
 *             .requestMatchers(OmniSecurity.PUBLIC_ACTUATOR).permitAll()
 *             .requestMatchers(HttpMethod.GET, "/api/v1/catalog/**").permitAll()
 *             .anyRequest().authenticated());
 *     return http.build();
 * }
 * </pre>
 */
public class OmniSecurity {

    public static final String[] PUBLIC_ACTUATOR = {"/actuator/health/**", "/actuator/info"};

    private final JsonSecurityErrorHandler errorHandler;
    private final JwtAuthenticationConverter jwtAuthenticationConverter;

    public OmniSecurity(JsonSecurityErrorHandler errorHandler, JwtAuthenticationConverter jwtAuthenticationConverter) {
        this.errorHandler = errorHandler;
        this.jwtAuthenticationConverter = jwtAuthenticationConverter;
    }

    public HttpSecurity applyDefaults(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler))
                .oauth2ResourceServer(o -> o
                        .authenticationEntryPoint(errorHandler)
                        .accessDeniedHandler(errorHandler)
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter)));
    }
}
