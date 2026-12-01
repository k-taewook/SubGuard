package com.subguard.backend.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityConfigTest {

    @Test
    void lanDevOriginAcceptsOnlyPrivateIpOnDevPort() {
        assertThat(SecurityConfig.lanDevOrigin("http://192.168.0.10:5173")).isTrue();
        assertThat(SecurityConfig.lanDevOrigin("http://10.200.2.201:5173")).isTrue();
        assertThat(SecurityConfig.lanDevOrigin("http://172.20.1.5:5173")).isTrue();

        assertThat(SecurityConfig.lanDevOrigin("http://172.32.1.5:5173")).isFalse();
        assertThat(SecurityConfig.lanDevOrigin("http://8.8.8.8:5173")).isFalse();
        assertThat(SecurityConfig.lanDevOrigin("http://192.168.0.10:3000")).isFalse();
        assertThat(SecurityConfig.lanDevOrigin("https://192.168.0.10:5173")).isFalse();
        // 내부 IP처럼 시작하는 도메인 이름은 받지 않는다
        assertThat(SecurityConfig.lanDevOrigin("http://192.168.0.10.evil.com:5173")).isFalse();
        assertThat(SecurityConfig.lanDevOrigin(null)).isFalse();
    }
}
