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

    // 学号认证：身份只取 JWT，请求体不接受 userId；screenshotUrl 为过渡字段，暂不落库。
    @PostMapping("/student-verify")
    public Map<String, Object> verifyStudent(@RequestBody VerifyStudentReq req, Principal principal) {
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
