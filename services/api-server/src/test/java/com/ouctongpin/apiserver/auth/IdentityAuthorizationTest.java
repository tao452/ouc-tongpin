package com.ouctongpin.apiserver.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.auth.controller.AuthController;
import com.ouctongpin.apiserver.auth.service.*;
import com.ouctongpin.apiserver.buddy.controller.BuddyController;
import com.ouctongpin.apiserver.buddy.service.BuddyService;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;
import com.ouctongpin.apiserver.moderation.ModerationClient;
import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Real security chain, signed JWTs, MyBatis and transactions; synthetic accounts in H2.
 * Beta 重构后 treehole / checkin 已下线，归属校验改用存活的 buddy need 接口；
 * 所有 auth 安全断言原样保留。
 */
@SpringBootTest(classes = IdentityAuthorizationTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:identity-security;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.sql.init.mode=never",
        "jwt.secret=identity-security-test-key-not-for-production-123456789",
        "auth.wechat.mock-enabled=true", "spring.main.banner-mode=off"
})
@AutoConfigureMockMvc
class IdentityAuthorizationTest {
    private static final String KEY = "identity-security-test-key-not-for-production-123456789";
    @Configuration @EnableAutoConfiguration
    @MapperScan("com.ouctongpin.apiserver.**.mapper")
    @Import({SecurityConfig.class, JwtUtil.class, WeChatSessionClient.class, IdentityRegistration.class,
            AuthService.class, AuthController.class, BuddyService.class, BuddyController.class,
            GlobalExceptionHandler.class})
    static class TestApplication {
        @Bean AnonymousIdGenerator aliases() {
            return new AnonymousIdGenerator("identity-alias-test-key-not-for-production-123456789");
        }
    }
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtUtil jwt;
    @Autowired IdentityRegistration registration;
    @MockBean ModerationClient moderation;
    @MockBean StringRedisTemplate redis;

    @BeforeEach void prepare() {
        jdbc.execute("DROP ALL OBJECTS");
        new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"))
                .execute(Objects.requireNonNull(jdbc.getDataSource()));
        when(moderation.requireAllowed(anyString())).thenAnswer(inv ->
                new ModerationClient.Result(true, inv.getArgument(0), java.util.List.of()));
    }

    private JsonNode login(String code) throws Exception {
        return json.readTree(mvc.perform(post("/api/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", code))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode publishNeed(JsonNode caller, String scene) throws Exception {
        String body = json.writeValueAsString(Map.of(
                "scene", scene,
                "time", "2040-01-01T10:00:00Z",
                "location", Map.of("address", "test-place"),
                "userId", 999999)); // 客户端伪造 userId，服务端必须忽略
        return json.readTree(mvc.perform(post("/api/match/needs")
                .header("Authorization", "Bearer " + caller.get("token").asText())
                .contentType("application/json").content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    @Test void unauthenticatedRequestsCannotReadOrWrite() throws Exception {
        mvc.perform(post("/api/match/needs/square").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/match/needs").contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM buddy_demand", Integer.class));
    }

    @Test void firstVisitCanBrowseButCannotPublishOrBindStudentNumber() throws Exception {
        JsonNode visitor = login("visitor");
        String token = "Bearer " + visitor.get("token").asText();
        assertTrue(visitor.get("needStudentVerify").asBoolean());
        assertTrue(jdbc.queryForObject("SELECT nickname FROM users", String.class).matches("海大同学 [0-9]{4}"));
        mvc.perform(post("/api/auth/student-verify").header("Authorization", token)
                .contentType("application/json").content("{\"studentId\":\"00000000000\"}"))
                .andExpect(status().isGone());
        mvc.perform(post("/api/match/needs").header("Authorization", token)
                .contentType("application/json").content("""
                    {"scene":"study","time":"2040-01-01T10:00:00Z","location":{"address":"test-place"}}
                    """)).andExpect(status().isForbidden());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM buddy_demand", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM auth WHERE student_no IS NOT NULL", Integer.class));
    }

    @Test void ownershipComesOnlyFromVerifiedToken() throws Exception {
        JsonNode alice = login("alice"), bob = login("bob");
        assertEquals(alice.get("userId").asLong(), jwt.verify(alice.get("token").asText()));
        jdbc.update("UPDATE auth SET verified=1 WHERE user_id IN (?,?)",
                alice.get("userId").asLong(), bob.get("userId").asLong());
        JsonNode a = publishNeed(alice, "private-a"), b = publishNeed(bob, "private-b");
        assertNotEquals(a.get("id").asText(), b.get("id").asText());
        assertEquals(alice.get("userId").asLong(), jwt.verify(alice.get("token").asText()));
        // 两条需求都按各自 token 的 userId 落库，绝不采用请求体里的 999999
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM buddy_demand WHERE user_id IN (?,?)",
                Integer.class, alice.get("userId").asLong(), bob.get("userId").asLong()));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM buddy_demand WHERE user_id=999999", Integer.class));
        assertTrue(jdbc.queryForList("SELECT openid FROM auth", String.class).stream()
                .allMatch(value -> value.matches("anon_v1_[A-Za-z0-9_-]{43}")));
    }

    @ParameterizedTest @ValueSource(strings = {
            "expired", "forged", "audience", "issuer", "subject", "no-expiry", "algorithm", "compressed"})
    void rejectsInvalidTokensWithoutEcho(String fault) throws Exception {
        JsonNode user = login("alice");
        JwtBuilder builder = Jwts.builder().setSubject(user.get("userId").asText())
                .setIssuer("ouc-tongpin").setAudience("ouc-miniprogram")
                .setIssuedAt(new Date()).setExpiration(new Date(System.currentTimeMillis() + 60_000));
        if (fault.equals("expired")) builder.setExpiration(new Date(1));
        if (fault.equals("audience")) builder.setAudience("another-app");
        if (fault.equals("issuer")) builder.setIssuer("another-issuer");
        if (fault.equals("subject")) builder.setSubject("9999999999999999999");
        if (fault.equals("no-expiry")) builder.setExpiration(null);
        if (fault.equals("compressed")) builder.compressWith(CompressionCodecs.DEFLATE);
        String key = fault.equals("forged") ? "different-identity-test-key-12345678901234567890" : KEY;
        String token = builder.signWith(Keys.hmacShaKeyFor(key.getBytes(StandardCharsets.UTF_8)),
                fault.equals("algorithm") ? SignatureAlgorithm.HS384 : SignatureAlgorithm.HS256).compact();
        String response = mvc.perform(post("/api/match/needs/square")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains(token));
    }

    @Test void disabledIdentityAndForgedAdminClaimsAreRejected() throws Exception {
        JsonNode user = login("alice");
        String elevated = Jwts.builder().setSubject(user.get("userId").asText())
                .setIssuer("ouc-tongpin").setAudience("ouc-miniprogram")
                .setIssuedAt(new Date()).setExpiration(new Date(System.currentTimeMillis() + 60000))
                .claim("roles", List.of("ADMIN")).signWith(
                        Keys.hmacShaKeyFor(KEY.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
        mvc.perform(get("/api/admin/identities").header("Authorization", "Bearer "
                + elevated)).andExpect(status().isForbidden());
        jdbc.update("UPDATE users SET deleted=1 WHERE id=?", user.get("userId").asLong());
        mvc.perform(post("/api/match/needs/square")
                .header("Authorization", "Bearer " + user.get("token").asText())
                .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"code\":\"alice\"}")).andExpect(status().isUnauthorized());
    }

    @Test void concurrentIdentityCreationHasOneMappingAndNoOrphanUsers() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<JsonNode>> results = new ArrayList<>();
            for (int n = 0; n < 4; n++) results.add(pool.submit(() -> login("same-concurrent-code")));
            Set<String> ids = new HashSet<>();
            for (Future<JsonNode> result : results) ids.add(result.get(10, TimeUnit.SECONDS).get("userId").asText());
            assertEquals(1, ids.size());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM auth", Integer.class));
        } finally { pool.shutdownNow(); }
    }
}
