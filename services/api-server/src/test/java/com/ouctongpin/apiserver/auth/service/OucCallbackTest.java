package com.ouctongpin.apiserver.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OucCallbackTest {
    @Test void sendsStateInsideRegisteredService() {
        var service = new OucVerifyService();
        var redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenReturn(mock(ValueOperations.class));
        ReflectionTestUtils.setField(service, "redis", redis);
        ReflectionTestUtils.setField(service, "loginUrl", "https://id.ouc.edu.cn/sso/login");
        ReflectionTestUtils.setField(service, "callbackBase", "https://app.example.org/");
        ReflectionTestUtils.setField(service, "validateUrl", "https://sso.example.org/serviceValidate");
        var result = service.issueUrl(5);
        String target = result.get("verifyUrl").toString().split("&service=")[1];
        assertEquals("https://app.example.org/api/auth/verify/callback?state=" + result.get("state"),
                URLDecoder.decode(target, StandardCharsets.UTF_8));
    }

    @Test void requiresPositiveTicketValidation() {
        String success = "<serviceResponse><authenticationSuccess><user>test</user></authenticationSuccess></serviceResponse>";
        assertTrue(OucVerifyService.successfulResponse(success));
        assertFalse(OucVerifyService.successfulResponse("<html>authenticationSuccess</html>"));
        assertFalse(OucVerifyService.successfulResponse(success.replace("test", "")));
    }
}
