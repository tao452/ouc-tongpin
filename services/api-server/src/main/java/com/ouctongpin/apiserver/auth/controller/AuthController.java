package com.ouctongpin.apiserver.auth.controller;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.auth.dto.LoginReq;
import com.ouctongpin.apiserver.auth.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    @Autowired private AuthService authService;

    // 契约：POST /api/auth/login -> { token, userId, isNewUser, needStudentVerify }
    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginReq req) {
        return authService.login(req.getCode());
    }

    // 仅供隔离的旧契约测试，常规环境使用校内统一认证。
    @org.springframework.beans.factory.annotation.Value("${auth.legacy-test-enabled:false}")
    private boolean legacyTestEnabled;
    @PostMapping("/student-verify")
    public Map<String, Object> verifyStudent(@RequestBody VerifyStudentReq req, Principal principal) {
        if (!legacyTestEnabled) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.GONE, "请通过学校统一身份认证登录");
        }
        return authService.verifyStudent(CallerIdentity.require(principal), req.getStudentId());
    }

    public static class VerifyStudentReq {
        private String studentId;
        private String screenshotUrl;
        public String getStudentId() { return studentId; }
        public void setStudentId(String studentId) { this.studentId = studentId; }
        public String getScreenshotUrl() { return screenshotUrl; }
        public void setScreenshotUrl(String screenshotUrl) { this.screenshotUrl = screenshotUrl; }
    }
}
