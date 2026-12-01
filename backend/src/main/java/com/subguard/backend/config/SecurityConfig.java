package com.subguard.backend.config;

import com.subguard.backend.controller.SpaController;
import com.subguard.backend.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.logout.HttpStatusReturningLogoutSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;
import java.util.regex.Pattern;

@Configuration
public class SecurityConfig {

    private final UserService userService;
    private final String frontendUrl;

    public SecurityConfig(UserService userService, @Value("${app.frontend-url}") String frontendUrl) {
        this.userService = userService;
        this.frontendUrl = frontendUrl;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/health", "/api/auth/guest").permitAll()
                        // 배포 시 Spring이 함께 서빙하는 React 정적 파일과 화면 경로(로그인 여부는 화면에서 /api/auth/me로 확인)
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/favicon.svg", "/icons.svg",
                                "/error").permitAll()
                        .requestMatchers(HttpMethod.GET, SpaController.ROUTES).permitAll()
                        .anyRequest().authenticated())
                // API 호출은 로그인 페이지로 302 리다이렉트 대신 401을 받아야 프론트가 처리할 수 있다
                .exceptionHandling(ex -> ex.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.withDefaults().matcher("/api/**")))
                .oauth2Login(oauth2 -> oauth2
                        // Spring 기본 로그인 페이지 대신 React 로그인 화면(/login)을 쓴다
                        .loginPage("/login")
                        .successHandler((request, response, authentication) -> {
                            userService.upsertFromGoogle((OAuth2User) authentication.getPrincipal());
                            response.sendRedirect(frontendUrl + "/");
                        })
                        .failureHandler((request, response, exception) ->
                                response.sendRedirect(frontendUrl + "/login?error")))
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler(new HttpStatusReturningLogoutSuccessHandler()));
        return http.build();
    }

    // 같은 네트워크(내부 IP: 10.x, 172.16~31.x, 192.168.x)에서 IP 주소로 연 개발 화면(5173)
    private static final Pattern LAN_DEV_ORIGIN = Pattern.compile(
            "http://(10(\\.\\d{1,3}){3}|172\\.(1[6-9]|2\\d|3[01])(\\.\\d{1,3}){2}|192\\.168(\\.\\d{1,3}){2}):5173");

    static boolean lanDevOrigin(String origin) {
        return origin != null && LAN_DEV_ORIGIN.matcher(origin).matches();
    }

    private CorsConfigurationSource corsConfigurationSource() {
        // FRONTEND_URL 외에 같은 네트워크의 다른 기기가 내 IP로 연 화면도 받는다
        CorsConfiguration config = new CorsConfiguration() {
            @Override
            public String checkOrigin(String origin) {
                String allowed = super.checkOrigin(origin);
                if (allowed == null && lanDevOrigin(origin)) {
                    return origin;
                }
                return allowed;
            }
        };
        config.setAllowedOrigins(List.of(frontendUrl));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
