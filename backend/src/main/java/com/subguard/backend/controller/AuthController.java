package com.subguard.backend.controller;

import com.subguard.backend.domain.User;
import com.subguard.backend.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class AuthController {

    private final UserService userService;
    private final SecurityContextRepository securityContextRepository = new HttpSessionSecurityContextRepository();

    public AuthController(UserService userService) {
        this.userService = userService;
    }

    public record MeResponse(String email, String name, boolean guest) {
    }

    @GetMapping("/api/auth/me")
    public MeResponse me(@AuthenticationPrincipal OAuth2User user, Authentication authentication) {
        return new MeResponse(user.getAttribute("email"), user.getAttribute("name"), UserService.isGuest(authentication));
    }

    // Google 계정 없이 시연할 수 있도록 빈 게스트 계정을 만들고, Google 로그인과 같은 형태의 세션을 만든다
    @PostMapping("/api/auth/guest")
    public MeResponse guestLogin(HttpServletRequest request, HttpServletResponse response) {
        HttpSession previous = request.getSession(false);
        if (previous != null) {
            previous.invalidate();
        }
        User user = userService.createGuest();
        OAuth2User principal = new DefaultOAuth2User(
                List.of(new SimpleGrantedAuthority("ROLE_GUEST")),
                Map.of("sub", user.getGoogleSub(), "email", user.getEmail(), "name", user.getName()),
                "sub");
        OAuth2AuthenticationToken authentication = new OAuth2AuthenticationToken(
                principal, principal.getAuthorities(), UserService.GUEST_REGISTRATION_ID);

        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        return new MeResponse(user.getEmail(), user.getName(), true);
    }
}
