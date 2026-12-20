package com.ouctongpin.apiserver.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.admin.controller.AdminStatsController;
import com.ouctongpin.apiserver.admin.service.AdminStatsService;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.auth.service.*;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * US-37: GET /api/admin/stats returns real DB counts, and admin role is granted ONLY
 * from the server-side allowlist — a self-reported roles claim in the JWT must not pass.
 */
@SpringBootTest(classes = AdminStatsHttpTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:admin-stats;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.sql.init.mode=never",
        "jwt.secret=admin-stats-test-key-not-for-production-1234567890",
        "auth.wechat.mock-enabled=true", "spring.main.banner-mode=off",
        // only user 1 is a server-side admin; 2 is a normal user
        "admin.allowed-user-ids=1"
})
@AutoConfigureMockMvc
class AdminStatsHttpTest {
    private static final String KEY = "admin-stats-test-key-not-for-production-1234567890";

    @Configuration @EnableAutoConfiguration
    @MapperScan("com.ouctongpin.apiserver.**.mapper")
    @Import({SecurityConfig.class, JwtUtil.class, WeChatSessionClient.class, IdentityRegistration.class,
            AuthService.class, AdminStatsService.class, AdminStatsController.class,
            GlobalExceptionHandler.class})
    static class TestApplication {
        @Bean AnonymousIdGenerator aliases() {
            return new AnonymousIdGenerator("admin-stats-alias-test-key-not-for-production-123");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtUtil jwt;
    @MockBean StringRedisTemplate redis;

    @BeforeEach void prepare() {
        jdbc.execute("DROP ALL OBJECTS");
        new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"))
                .execute(Objects.requireNonNull(jdbc.getDataSource()));
        // seed users: 1 (admin), 2 (normal); verified = user 1 only
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (1, 'admin', 0)");
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (2, 'student', 0)");
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (3, 'deleted-user', 1)");
        jdbc.update("INSERT INTO auth(user_id, student_no) VALUES (1, '20260001')");
        // demands: 2 open + 1 closed + 1 soft-deleted
        jdbc.update("INSERT INTO buddy_demand(user_id, scene, status, deleted) VALUES (1,'球','OPEN',0)");
        jdbc.update("INSERT INTO buddy_demand(user_id, scene, status, deleted) VALUES (2,'饭','OPEN',0)");
        jdbc.update("INSERT INTO buddy_demand(user_id, scene, status, deleted) VALUES (2,'课','CLOSED',0)");
        jdbc.update("INSERT INTO buddy_demand(user_id, scene, status, deleted) VALUES (2,'删','OPEN',1)");
    }

    private String token(long id) { return jwt.generateToken(id); }

    private String tokenWithAdminClaim(long id) {
        return Jwts.builder().setSubject(Long.toString(id)).setIssuer("ouc-tongpin")
                .setAudience("ouc-miniprogram").setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .claim("roles", List.of("ADMIN"))
                .signWith(Keys.hmacShaKeyFor(KEY.getBytes(StandardCharsets.UTF_8)),
                        SignatureAlgorithm.HS256).compact();
    }

    @Test void allowlistedAdminGetsRealCounts() throws Exception {
        JsonNode data = json.readTree(mvc.perform(get("/api/admin/stats")
                        .header("Authorization", "Bearer " + token(1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsString()).get("data");
        assertEquals(3, data.get("demandTotal").asLong());      // 2 open + 1 closed, deleted excluded
        assertEquals(2, data.get("openDemandTotal").asLong());
        assertEquals(2, data.get("userTotal").asLong());        // deleted user excluded
        assertEquals(1, data.get("verifiedUserTotal").asLong());
        assertNull(data.get("teamTotal"), "组队空间已下线，统计不再返回 teamTotal");
        assertFalse(data.get("computedAt").isNull());
    }

    @Test void verificationCountIncludesCasAndExcludesBlankStudentNumbers() throws Exception {
        jdbc.update("INSERT INTO auth(user_id, student_no, verified) VALUES (2, '   ', 0)");
        mvc.perform(get("/api/admin/stats").header("Authorization", "Bearer " + token(1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.verifiedUserTotal").value(1));
        jdbc.update("UPDATE auth SET student_no=NULL, verified=1 WHERE user_id=2");
        mvc.perform(get("/api/admin/stats").header("Authorization", "Bearer " + token(1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.verifiedUserTotal").value(2));
    }

    @Test void nonAllowlistedUserIsForbidden() throws Exception {
        mvc.perform(get("/api/admin/stats").header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isForbidden());
    }

    @Test void selfReportedAdminClaimIsIgnored() throws Exception {
        // user 2 signs a token claiming ADMIN; the server must still reject it.
        mvc.perform(get("/api/admin/stats")
                        .header("Authorization", "Bearer " + tokenWithAdminClaim(2)))
                .andExpect(status().isForbidden());
    }

    @Test void unauthenticatedIsRejected() throws Exception {
        mvc.perform(get("/api/admin/stats")).andExpect(status().isUnauthorized());
    }
}
