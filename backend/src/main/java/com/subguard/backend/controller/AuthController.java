package com.subguard.backend.controller;

import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class AuthController {

    @GetMapping("/api/auth/me")
    public Map<String, Object> me(java.security.Principal principal) {
        if (principal == null) {
            return Map.of("authenticated", false);
        }
        OAuth2User user = (OAuth2User) principal;
        return Map.of(
                "authenticated", true,
                "email", user.getAttribute("email"),
                "name", user.getAttribute("name"));
    }
}
