package com.ouctongpin.apiserver.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ouctongpin.apiserver.auth.config.JwtUtil;
import com.ouctongpin.apiserver.auth.entity.Auth;
import com.ouctongpin.apiserver.auth.entity.User;
import com.ouctongpin.apiserver.auth.mapper.AuthMapper;
import com.ouctongpin.apiserver.auth.mapper.UserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;

import java.util.HashMap;
import java.util.Map;

@Service
public class AuthService {
    @Autowired private UserMapper userMapper;
    @Autowired private AuthMapper authMapper;
    @Autowired private JwtUtil jwtUtil;
    @Autowired private WeChatSessionClient wechat;
    @Autowired private IdentityRegistration registration;
    @Autowired private AnonymousIdGenerator anonymousIds;

    // 契约响应：{ token, userId, isNewUser, needStudentVerify }
    public Map<String, Object> login(String code) {
        String lookup = anonymousIds.generate(wechat.exchange(code), "wechat-login");
        Auth auth = find(lookup);
        Long userId;
        boolean isNewUser;
        if (auth == null) {
            try {
                userId = registration.create(lookup);
                isNewUser = true;
            } catch (DuplicateKeyException concurrentLogin) {
                // The separate transaction rolled back the losing user's insert.
                auth = find(lookup);
                if (auth == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
                userId = auth.getUserId();
                isNewUser = false;
            }
        } else {
            userId = auth.getUserId();
            isNewUser = false;
        }

        User user = userMapper.selectById(userId);
        if (user == null || !Integer.valueOf(0).equals(user.getDeleted())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        String token = jwtUtil.generateToken(userId);
        Map<String, Object> res = new HashMap<>();
        res.put("token", token);
        res.put("userId", String.valueOf(userId));
        res.put("isNewUser", isNewUser);
        // 兼容两条认证路径：CAS 登录成功(verified) 或 旧学号认证(student_no) 任一满足即视为已认证。
        boolean verified = auth != null && Boolean.TRUE.equals(auth.getVerified());
        boolean boundStudentNo = auth != null && auth.getStudentNo() != null
                && !auth.getStudentNo().isBlank();
        res.put("needStudentVerify", !(verified || boundStudentNo));
        return res;
    }

    /** 学号认证：11 位数字，重复绑定返回 409；身份只从 userId 传入，不接受客户端自报。 */
    public Map<String, Object> verifyStudent(long userId, String studentId) {
        if (studentId == null || !studentId.matches("\\d{11}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "学号必须是 11 位数字");

        Auth mine = authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getUserId, userId));
        Auth duplicate = authMapper.selectOne(new LambdaQueryWrapper<Auth>()
                .eq(Auth::getStudentNo, studentId).ne(Auth::getUserId, userId));
        if (duplicate != null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该学号已被其他账号绑定");

        if (mine == null) {
            mine = new Auth();
            mine.setUserId(userId);
            mine.setCreatedAt(java.time.LocalDateTime.now());
            mine.setStudentNo(studentId);
            try {
                authMapper.insert(mine);
            } catch (DuplicateKeyException concurrent) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "认证提交冲突，请重试");
            }
        } else {
            mine.setStudentNo(studentId);
            authMapper.updateById(mine);
        }
        // 学号认证与 CAS 认证状态保持一致：两条路径任一成功即 verified=true。
        if (!Boolean.TRUE.equals(mine.getVerified())) {
            mine.setVerified(Boolean.TRUE);
            mine.setVerifiedAt(java.time.LocalDateTime.now());
            authMapper.updateById(mine);
        }

        Map<String, Object> res = new HashMap<>();
        res.put("status", "VERIFIED");
        return res;
    }

    private Auth find(String lookup) {
        return authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getOpenid, lookup));
    }
}
