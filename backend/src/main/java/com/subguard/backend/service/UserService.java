package com.subguard.backend.service;

import com.subguard.backend.domain.User;
import com.subguard.backend.repository.UserRepository;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {

    private final UserRepository userRepository;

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

    @Transactional(readOnly = true)
    public User current(OAuth2User principal) {
        String sub = principal.getAttribute("sub");
        return userRepository.findByGoogleSub(sub)
                .orElseThrow(() -> new IllegalStateException("로그인한 사용자가 DB에 없습니다: 다시 로그인하세요."));
    }
}
