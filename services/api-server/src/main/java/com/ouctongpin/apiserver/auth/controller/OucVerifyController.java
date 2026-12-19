package com.ouctongpin.apiserver.auth.controller;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.auth.service.OucVerifyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.Map;

/**
 * 校内身份认证（CAS 回调）接口。
 * 单独放一个 Controller，避免改动 AuthController 影响既有单测的 @Import 列表。
 */
@RestController
@RequestMapping("/api/auth/verify")
public class OucVerifyController {

    @Autowired private OucVerifyService oucVerifyService;

    /** 生成 ouc 登录地址；前端拿到后用 web-view 打开。 */
    @GetMapping("/url")
    public Map<String, Object> url(Principal principal) {
        return oucVerifyService.issueUrl(CallerIdentity.require(principal));
    }

    /** 查询认证结果；前端在 web-view 回调后轮询此接口。 */
    @GetMapping("/status")
    public Map<String, Object> status(Principal principal) {
        return oucVerifyService.status(CallerIdentity.require(principal));
    }

    /**
     * CAS 登录成功后的回调地址。浏览器/web-view 直接跳转过来，不携带 JWT，故 SecurityConfig 放行。
     * 校验成功后渲染一个小页面提示用户返回小程序；前端另用 /status 轮询结果。
     */
    @GetMapping(value = "/callback", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> callback(@RequestParam(required = false) String state,
                                           @RequestParam(required = false) String ticket,
                                           @RequestParam(required = false, defaultValue = "success") String outcome) {
        boolean ok;
        try {
            // 演示环境里 ouc 失败跳回时用 outcome=failed，避免误判为成功。
            if ("failed".equalsIgnoreCase(outcome)) {
                throw new IllegalStateException("外部登录未成功");
            }
            oucVerifyService.callback(state, ticket);
            ok = true;
        } catch (RuntimeException e) {
            ok = false;
        }
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(page(ok));
    }

    private static String page(boolean ok) {
        String title = ok ? "认证成功" : "认证未通过";
        String tip = ok ? "校内账号登录成功，身份认证已完成，请返回小程序。"
                        : "未能完成校内登录或校验失败，请返回小程序重新发起认证。";
        return """
                <!doctype html>
                <html lang="zh-CN"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>%s</title>
                <style>
                  body{margin:0;height:100vh;display:flex;align-items:center;justify-content:center;
                    font-family:-apple-system,BlinkMacSystemFont,"PingFang SC",sans-serif;background:#f5f6f8;color:#222831}
                  .card{width:82%%;max-width:420px;background:#fff;border-radius:16px;padding:40px 28px;text-align:center;
                    box-shadow:0 8px 30px rgba(0,0,0,.06)}
                  .icon{font-size:64px;line-height:1}
                  h1{font-size:22px;margin:20px 0 12px}
                  p{font-size:15px;line-height:1.7;color:#6b7280;margin:0}
                </style></head><body>
                <div class="card"><div class="icon">%s</div><h1>%s</h1><p>%s</p></div>
                </body></html>
                """.formatted(title, ok ? "✅" : "⚠️", title, tip);
    }
}
