package com.ouctongpin.apiserver.auth.controller;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.security.Principal;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/auth/verify/email")
public class CampusEmailController {
    private static final SecureRandom RNG = new SecureRandom();
    private static final DefaultRedisScript<Long> CHECK = new DefaultRedisScript<>("""
        local stored = redis.call('GET', KEYS[1])
        if not stored then return 0 end
        if stored == ARGV[1] then
          redis.call('DEL', KEYS[1], KEYS[2])
          return 1
        end
        local n = redis.call('INCR', KEYS[2])
        if n == 1 then redis.call('EXPIRE', KEYS[2], 300) end
        if n >= 5 then redis.call('DEL', KEYS[1], KEYS[2]) end
        return 0
        """, Long.class);
    private static final DefaultRedisScript<Long> LIMIT = new DefaultRedisScript<>("""
        local n = redis.call('INCR', KEYS[1])
        if n == 1 then redis.call('EXPIRE', KEYS[1], 3600) end
        return n
        """, Long.class);
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final AnonymousIdGenerator aliases;
    private final JavaMailSenderImpl mail = new JavaMailSenderImpl();
    private final String from;
    private final boolean configured;
    @Value("${campus.mail.test-recipient:}")
    private String testRecipient;

    public CampusEmailController(JdbcTemplate db, StringRedisTemplate redis, AnonymousIdGenerator aliases,
            @Value("${campus.mail.host:}") String host, @Value("${campus.mail.port:587}") int port,
            @Value("${campus.mail.username:}") String username, @Value("${campus.mail.password:}") String password,
            @Value("${campus.mail.from:}") String from, @Value("${auth.wechat.mock-enabled:false}") boolean mock) {
        this.db = db;
        this.redis = redis;
        this.aliases = aliases;
        this.from = from;
        mail.setHost(host);
        mail.setPort(port);
        mail.setDefaultEncoding("UTF-8");
        var props = mail.getJavaMailProperties();
        boolean sandbox = mock && "mailpit".equals(host) && port == 1025;
        configured = !host.isBlank() && !from.isBlank()
                && (sandbox || (!username.isBlank() && !password.isBlank()));
        if (!sandbox) {
            mail.setUsername(username);
            mail.setPassword(password);
            props.setProperty("mail.smtp.auth", "true");
            props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
            if (port == 465) props.setProperty("mail.smtp.ssl.enable", "true");
            else {
                props.setProperty("mail.smtp.starttls.enable", "true");
                props.setProperty("mail.smtp.starttls.required", "true");
            }
        }
        for (String option : List.of("connectiontimeout", "timeout", "writetimeout"))
            props.setProperty("mail.smtp." + option, "7000");
    }

    public record Input(String email, String code) {
        @Override public String toString() { return "Input[private]"; }
    }

    static String address(String raw) {
        String value = raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
        if (!value.matches("[a-z0-9][a-z0-9._-]{0,63}@stu[.]ouc[.]edu[.]cn")
                || value.contains("..") || value.contains(".@"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入海大学生邮箱");
        return value;
    }

    private void limit(String key) {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", Duration.ofSeconds(60)))
                || redis.execute(LIMIT, List.of(key + ":hour")) > 8)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "发送过于频繁，请稍后再试");
    }

    @PostMapping("/send")
    public Map<String, Object> send(Principal principal, @RequestBody Input input) {
        long user = CallerIdentity.require(principal);
        String email = address(input.email());
        if (!testRecipient.isBlank() && !email.equalsIgnoreCase(testRecipient))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "本次测试仅允许发送到指定的学生邮箱");
        String id = aliases.generate(email, "student-email");
        if (!configured)
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "发信服务尚未配置");
        limit("campus:send:user:" + user);
        limit("campus:send:address:" + id);
        if (redis.execute(LIMIT, List.of("campus:send:total")) > 300)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "请稍后再试");
        String code = String.format(Locale.ROOT, "%06d", RNG.nextInt(1000000));
        String key = "campus:otp:" + user;
        String digest = aliases.generate(user + ":" + id + ":" + code, "student-code");
        redis.delete(key + ":tries");
        redis.opsForValue().set(key, digest, Duration.ofMinutes(5));
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject("OUC同频 · 校园邮箱验证码");
        message.setText("你的验证码为 " + code + "，5 分钟内有效。请勿转发给他人。如非本人操作，请忽略。");
        try {
            mail.send(message);
        } catch (org.springframework.mail.MailException failure) {
            redis.delete(key);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "邮件发送失败，请稍后重试");
        }
        return Map.of("sent", true, "expiresIn", 300);
    }

    @Transactional
    @PostMapping("/confirm")
    public Map<String, Boolean> confirm(Principal principal, @RequestBody Input input) {
        long user = CallerIdentity.require(principal);
        String id = aliases.generate(address(input.email()), "student-email");
        String key = "campus:otp:" + user;
        if (input.code() == null || !input.code().matches("[0-9]{6}") ||
                !Long.valueOf(1).equals(redis.execute(CHECK, List.of(key, key + ":tries"),
                        aliases.generate(user + ":" + id + ":" + input.code(), "student-code"))))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "验证码错误或已过期，请检查后重试");
        try {
            db.update("INSERT INTO campus_email_binding(user_id,email_key) VALUES (?,?)", user, id);
        } catch (DuplicateKeyException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账号或邮箱已绑定，请检查认证状态");
        }
        if (db.update("UPDATE auth SET verified=1,verified_at=CURRENT_TIMESTAMP WHERE user_id=?", user) != 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账号状态异常，请重新登录");
        return Map.of("verified", true);
    }
}
