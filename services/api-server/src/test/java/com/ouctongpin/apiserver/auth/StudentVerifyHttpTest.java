package com.ouctongpin.apiserver.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.auth.controller.AuthController;
import com.ouctongpin.apiserver.auth.controller.OucVerifyController;
import com.ouctongpin.apiserver.auth.service.*;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real security chain, signed JWTs and MyBatis for POST /api/auth/student-verify. */
@SpringBootTest(classes = StudentVerifyHttpTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:student-verify;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.sql.init.mode=never",
        "jwt.secret=student-verify-test-key-not-for-production-1234567890",
        "auth.legacy-test-enabled=true", "auth.wechat.mock-enabled=true", "spring.main.banner-mode=off"
})
@AutoConfigureMockMvc
class StudentVerifyHttpTest {
    @Configuration @EnableAutoConfiguration
    @MapperScan("com.ouctongpin.apiserver.**.mapper")
    @Import({SecurityConfig.class, JwtUtil.class, WeChatSessionClient.class, IdentityRegistration.class,
            AuthService.class, AuthController.class, OucVerifyController.class, OucVerifyService.class,
            GlobalExceptionHandler.class})
    static class TestApplication {
        @Bean AnonymousIdGenerator aliases() {
            return new AnonymousIdGenerator("student-verify-alias-test-key-not-for-production-123");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @org.springframework.boot.test.mock.mockito.MockBean StringRedisTemplate redis;

    @BeforeEach void prepare() {
        jdbc.execute("DROP ALL OBJECTS");
        new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"))
                .execute(Objects.requireNonNull(jdbc.getDataSource()));
    }

    private JsonNode login(String code) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("code", code))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private org.springframework.test.web.servlet.ResultActions verify(String token, String body) throws Exception {
        return mvc.perform(post("/api/auth/student-verify")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test void verificationStatusAgreesWithLoginForBothPaths() throws Exception {
        JsonNode user = login("campus-status");
        for (String path : new String[]{"unverified", "legacy", "cas"}) {
            boolean verified = !path.equals("unverified");
            jdbc.update("UPDATE auth SET student_no=?, verified=? WHERE user_id=?",
                    path.equals("legacy") ? "SYNTHETIC" : null, path.equals("cas") ? 1 : 0,
                    user.get("userId").asLong());
            mvc.perform(get("/api/auth/verify/status")
                            .header("Authorization", "Bearer " + user.get("token").asText()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.verified").value(verified))
                    .andExpect(jsonPath("$.needStudentVerify").value(!verified));
            assertEquals(!verified, login("campus-status").get("needStudentVerify").asBoolean());
        }
    }

    @Test void anonymousRequestIsRejected() throws Exception {
        verify("", json.writeValueAsString(Map.of("studentId", "12345678901")))
                .andExpect(status().isUnauthorized());
    }

    @Test void verifyPersistsStudentNoAndMarksVerified() throws Exception {
        JsonNode user = login("alice-verify");
        String token = user.get("token").asText();
        long userId = user.get("userId").asLong();

        verify(token, json.writeValueAsString(Map.of("studentId", "12345678901", "screenshotUrl", "https://x/y.png")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("VERIFIED"));

        assertEquals("12345678901", jdbc.queryForObject(
                "SELECT student_no FROM auth WHERE user_id=?", String.class, userId));
        // needStudentVerify 在登录时计算；认证后重新登录应返回 false。
        assertFalse(login("alice-verify").get("needStudentVerify").asBoolean());
    }

    @Test void invalidStudentIdIsRejectedWithoutWriting() throws Exception {
        JsonNode user = login("bob-verify");
        String token = user.get("token").asText();
        long userId = user.get("userId").asLong();

        verify(token, json.writeValueAsString(Map.of("studentId", "12345")))
                .andExpect(status().isBadRequest());
        assertEquals(null, jdbc.queryForObject(
                "SELECT student_no FROM auth WHERE user_id=?", String.class, userId));
    }

    @Test void duplicateStudentIdIsRejected() throws Exception {
        JsonNode alice = login("alice-dup"), bob = login("bob-dup");
        verify(alice.get("token").asText(), json.writeValueAsString(Map.of("studentId", "12345678901")))
                .andExpect(status().isOk());
        verify(bob.get("token").asText(), json.writeValueAsString(Map.of("studentId", "12345678901")))
                .andExpect(status().isConflict());
    }

    @Test void identityComesOnlyFromTokenEvenWhenBodyCarriesUserId() throws Exception {
        JsonNode alice = login("alice-owner"), bob = login("bob-owner");
        long bobId = bob.get("userId").asLong();

        verify(alice.get("token").asText(), json.writeValueAsString(Map.of(
                "studentId", "12345678901", "userId", bobId)))
                .andExpect(status().isOk());

        assertEquals("12345678901", jdbc.queryForObject(
                "SELECT student_no FROM auth WHERE user_id=?", String.class, alice.get("userId").asLong()));
        assertEquals(null, jdbc.queryForObject(
                "SELECT student_no FROM auth WHERE user_id=?", String.class, bobId));
    }
}
