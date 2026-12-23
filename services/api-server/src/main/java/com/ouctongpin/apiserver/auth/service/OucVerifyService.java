package com.ouctongpin.apiserver.auth.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ouctongpin.apiserver.auth.entity.Auth;
import com.ouctongpin.apiserver.auth.mapper.AuthMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 校内身份认证（CAS 回调方案）。
 *
 * 流程：
 *   1) 前端登录成功后调 /api/auth/verify/url，本服务生成一次性 state 存入 Redis，
 *      返回 学校统一登录地址（service 指向后端回调，并带 state）。
 *   2) 前端用 web-view 打开该地址，用户在 ouc 页面完成登录（不进入信息门户）。
 *   3) ouc 登录成功后携带 ticket 跳回 /api/auth/verify/callback，本服务校验 state，
 *      向 CAS 的 serviceValidate 校验 ticket；只要登录成功即置 auth.verified = true。
 *   4) 前端轮询 /api/auth/verify/status 拿到 verified 结果。
 *
 * 安全要点：state 随机、一次性、短 TTL、绑定 userId；ticket 由后端向 CAS 校验，
 * 不信任前端传来的任何"登录成功"标志；成功记录只写 verified，不从页面抓学号/姓名。
 */
@Service
public class OucVerifyService {

    private static final String STATE_PREFIX = "auth:ouc:state:";
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private AuthMapper authMapper;
    @Autowired private StringRedisTemplate redis;

    /** CAS / 统一身份认证登录入口；以实际 ouc 暴露的端点为准，可用环境变量覆盖。 */
    @Value("${auth.ouc.login-url:https://id.ouc.edu.cn/sso/login}")
    private String loginUrl;

    @Value("${campus.mail.host:}")
    private String mailHost;

    /** CAS 票据校验端点（serviceValidate）。 */
    @Value("${auth.ouc.validate-url:}")
    private String validateUrl;

    /** 回调地址对外基址，使用已登记的 HTTPS 地址；service = 基址 + /api/auth/verify/callback。 */
    @Value("${auth.ouc.callback-base:}")
    private String callbackBase;

    /** state 有效期（秒），默认 5 分钟。 */
    @Value("${auth.ouc.state-ttl-seconds:300}")
    private long stateTtlSeconds;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    /** 生成登录地址：返回 { verifyUrl, state, expiresIn }。 */
    public Map<String, Object> issueUrl(long userId) {
        if (!callbackBase.startsWith("https://") || !validateUrl.startsWith("https://")) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "尚未配置学校认证回调和票据校验地址");
        }
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        redis.opsForValue().set(STATE_PREFIX + state, String.valueOf(userId),
                stateTtlSeconds, TimeUnit.SECONDS);

        String verifyUrl = loginUrl + (loginUrl.contains("?") ? "&" : "?")
                + "noAutoRedirect=1&service=" + enc(serviceUrl(state));

        Map<String, Object> res = new HashMap<>();
        res.put("verifyUrl", verifyUrl);
        res.put("state", state);
        res.put("expiresIn", stateTtlSeconds);
        return res;
    }

    /**
     * 回调校验：state 必须存在且未过期（一次性消费），ticket 由后端向 CAS 校验。
     * 成功则置 auth.verified = true。返回当前用户是否已认证。
     */
    public boolean callback(String state, String ticket) {
        if (state == null || state.isBlank() || ticket == null || ticket.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "认证回调参数不完整");
        }
        String key = STATE_PREFIX + state;
        String rawUserId = redis.opsForValue().getAndDelete(key);
        if (rawUserId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "认证请求已过期，请重新发起");
        }
        long userId;
        try {
            userId = Long.parseLong(rawUserId);
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "认证请求无效");
        }

        if (!validateTicket(ticket, serviceUrl(state))) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "校内登录校验未通过");
        }

        Auth auth = authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getUserId, userId));
        if (auth == null) {
            auth = new Auth();
            auth.setUserId(userId);
            auth.setCreatedAt(LocalDateTime.now());
            auth.setVerified(Boolean.TRUE);
            auth.setVerifiedAt(LocalDateTime.now());
            authMapper.insert(auth);
        } else {
            auth.setVerified(Boolean.TRUE);
            auth.setVerifiedAt(LocalDateTime.now());
            authMapper.updateById(auth);
        }
        return true;
    }

    /** 查询当前用户的认证状态。 */
    public Map<String, Object> status(long userId) {
        Auth auth = authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getUserId, userId));
        boolean verified = CampusVerification.isVerified(auth);
        Map<String, Object> res = new HashMap<>();
        res.put("verified", verified);
        if ("mailpit".equals(mailHost)) res.put("localInbox", true);
        res.put("needStudentVerify", !verified);
        return res;
    }

    /** 兼容旧学号认证：把 verified 一并置位，避免两条认证路径状态不一致。 */
    public void markVerifiedByStudentNo(long userId) {
        Auth auth = authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getUserId, userId));
        if (auth == null) return;
        auth.setVerified(Boolean.TRUE);
        auth.setVerifiedAt(LocalDateTime.now());
        authMapper.updateById(auth);
    }

    // 申请与校验票据必须使用完全相同的 service，CAS 回跳时保留本次 state。
    private String serviceUrl(String state) {
        return callbackBase.replaceFirst("/+$", "") + "/api/auth/verify/callback?state=" + enc(state);
    }

    /** 向 CAS 校验 ticket；只有 authenticationSuccess 才返回 true。 */
    private boolean validateTicket(String ticket, String service) {
        String url = validateUrl + "?ticket=" + enc(ticket) + "&service=" + enc(service);
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8)).GET().build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) return false;
            String body = resp.body() == null ? "" : resp.body();
            return successfulResponse(body);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "校内认证服务暂不可用");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "校内认证服务暂不可用");
        }
    }

    static boolean successfulResponse(String body) {
        try {
            var factory = javax.xml.parsers.DocumentBuilderFactory.newNSInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var xml = factory.newDocumentBuilder().parse(new org.xml.sax.InputSource(new java.io.StringReader(body)));
            var xpath = javax.xml.xpath.XPathFactory.newInstance().newXPath();
            String path = "/*[local-name()='serviceResponse']/*[local-name()='authenticationSuccess']/*[local-name()='user']";
            return !xpath.evaluate(path, xml).isBlank();
        } catch (Exception invalidResponse) {
            return false;
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
