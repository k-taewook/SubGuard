package com.subguard.backend.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

// 배포 시 React 화면 경로로 직접 들어오거나 새로고침해도 index.html을 돌려준다
@Controller
public class SpaController {

    // frontend/src/App.tsx의 라우트와 맞춘다
    public static final String[] ROUTES = {
            "/login", "/mail", "/transactions", "/subscriptions", "/spending", "/calendar", "/chatbot"};

    @GetMapping({"/login", "/mail", "/transactions", "/subscriptions", "/spending", "/calendar", "/chatbot"})
    public String forward() {
        return "forward:/index.html";
    }
}
