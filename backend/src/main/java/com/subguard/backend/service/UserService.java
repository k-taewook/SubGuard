package com.subguard.backend.service;

import com.subguard.backend.domain.User;
import com.subguard.backend.repository.UserRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class UserService {

    // 게스트 세션을 Google 로그인과 구분하기 위한 등록 ID
    public static final String GUEST_REGISTRATION_ID = "guest";

    private final UserRepository userRepository;

    public static boolean isGuest(Authentication authentication) {
        return authentication instanceof OAuth2AuthenticationToken oauth
                && GUEST_REGISTRATION_ID.equals(oauth.getAuthorizedClientRegistrationId());
    }

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional
    public User upsertFromGoogle(OAuth2User principal) {
        String sub = principal.getAttribute("sub");
        String email = principal.getAttribute("email");
        User user = userRepository.findByGoogleSub(sub)
                .or(() -> userRepository.findByEmail(email))
                .orElseGet(User::new);
        user.setGoogleSub(sub);
        user.setEmail(email);
        user.setName(principal.getAttribute("name"));
        return userRepository.save(user);
    }

    // 시연용으로 누를 때마다 빈 계정을 새로 만든다. google_sub 자리에 게스트 식별자를 넣어 current()로 그대로 찾는다
    @Transactional
    public User createGuest() {
        String id = "guest-" + UUID.randomUUID();
        User user = new User();
        user.setGoogleSub(id);
        user.setEmail(id + "@guest.subguard");
        user.setName("게스트");
        return userRepository.save(user);
    }

    @Transactional(readOnly = true)
    public User current(OAuth2User principal) {
        String sub = principal.getAttribute("sub");
        return userRepository.findByGoogleSub(sub)
                .orElseThrow(() -> new IllegalStateException("로그인한 사용자가 DB에 없습니다: 다시 로그인하세요."));
    }
}
