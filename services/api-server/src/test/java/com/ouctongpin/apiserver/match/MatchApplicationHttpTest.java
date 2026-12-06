package com.ouctongpin.apiserver.match;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.auth.service.*;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.match.controller.MatchApplicationController;
import com.ouctongpin.apiserver.match.service.MatchApplicationService;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** US-19: three application entries share one API; identity and boundaries are server-enforced. */
@SpringBootTest(classes = MatchApplicationHttpTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:match-application;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.sql.init.mode=never",
        "jwt.secret=match-application-test-key-not-for-production-1234567890",
        "auth.wechat.mock-enabled=true", "spring.main.banner-mode=off",
        "admin.allowed-user-ids="
})
@AutoConfigureMockMvc
class MatchApplicationHttpTest {
    private static final Long DEMAND_ID = 1L;

    @Configuration @EnableAutoConfiguration
    @MapperScan("com.ouctongpin.apiserver.**.mapper")
    @Import({SecurityConfig.class, JwtUtil.class, WeChatSessionClient.class, IdentityRegistration.class,
            AuthService.class, MatchApplicationService.class, MatchApplicationController.class,
            GlobalExceptionHandler.class})
    static class TestApplication {
        @Bean AnonymousIdGenerator aliases() {
            return new AnonymousIdGenerator("match-application-alias-test-key-not-for-production-123");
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
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (1, '申请人', 0)");
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (2, '对方', 0)");
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (3, '未认证', 0)");
        jdbc.update("INSERT INTO auth(user_id, student_no) VALUES (1, '20260001')");
        jdbc.update("INSERT INTO auth(user_id, student_no) VALUES (2, '20260002')");
        jdbc.update("INSERT INTO buddy_demand(id, user_id, scene, status, deleted) VALUES (1, 2, '篮球', 'OPEN', 0)");
    }

    private String token(long id) { return jwt.generateToken(id); }

    private String body(String source, Long target, Long demandId, String context) throws Exception {
        StringBuilder b = new StringBuilder("{\"source\":\"").append(source)
                .append("\",\"targetUserId\":").append(target);
        if (demandId != null) b.append(",\"demandId\":").append(demandId);
        if (context != null) b.append(",\"context\":\"").append(context).append("\"");
        return b.append("}").toString();
    }

    @Test void profileEntryCreatesPendingApplication() throws Exception {
        JsonNode data = json.readTree(new String(mvc.perform(post("/api/match/applications")
                        .header("Authorization", "Bearer " + token(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("PROFILE", 2L, null, "一起打球？"))
                ).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals("PROFILE", data.get("source").asText());
        assertEquals("PENDING", data.get("status").asText());
        assertTrue(data.get("demandId").isNull());
        assertEquals(2, data.get("counterpartUserId").asInt());
        assertEquals("对方", data.get("counterpartNickname").asText());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM match_application", Integer.class));
    }

    @Test void statusEntryAddsResponseContext() throws Exception {
        JsonNode data = json.readTree(new String(mvc.perform(post("/api/match/applications")
                        .header("Authorization", "Bearer " + token(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("STATUS", 2L, null, "今晚"))
                ).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals("回应你的状态：今晚", data.get("context").asText());
    }

    @Test void needsEntryUsesDemandOwner() throws Exception {
        JsonNode data = json.readTree(new String(mvc.perform(post("/api/match/applications")
                        .header("Authorization", "Bearer " + token(1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("NEEDS", 2L, DEMAND_ID, null))
                ).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals(DEMAND_ID, data.get("demandId").asLong());
    }

    @Test void duplicateSelfAndUnverifiedAreRejected() throws Exception {
        String first = body("PROFILE", 2L, null, null);
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(first)).andExpect(status().isOk());
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(first))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("你已经申请过，请勿重复提交"));
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("PROFILE", 1L, null, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("不能向自己申请"));
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(3))
                .contentType(MediaType.APPLICATION_JSON).content(body("PROFILE", 2L, null, null)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("请先完成学号认证"));
    }

    @Test void demandOwnerMismatchIsRejected() throws Exception {
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("NEEDS", 3L, DEMAND_ID, null)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("需求发布人与申请对象不一致"));
    }

    @Test void inboxAndAcceptAreRestrictedToTargetUser() throws Exception {
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("PROFILE", 2L, null, null)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/match/applications/1/accept")
                        .header("Authorization", "Bearer " + token(3)))
                .andExpect(status().isForbidden());
        JsonNode data = json.readTree(new String(mvc.perform(post("/api/match/applications/1/accept")
                        .header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals("ACCEPTED", data.get("status").asText());
        assertEquals(1, data.get("counterpartUserId").asInt());

        JsonNode inbox = json.readTree(new String(mvc.perform(get("/api/match/applications?role=INBOUND")
                        .header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals(1, inbox.size());
        assertEquals("ACCEPTED", inbox.get(0).get("status").asText());
        assertEquals("申请人", inbox.get(0).get("counterpartNickname").asText());

        mvc.perform(post("/api/match/applications/1/accept")
                        .header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isConflict());
    }

    @Test void crossEntryDuplicateSamePersonIsRejected() throws Exception {
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("PROFILE", 2L, null, null)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("STATUS", 2L, null, "今晚")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("你已经申请过，请勿重复提交"));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM match_application", Integer.class));
    }

    @Test void differentDemandsOnSamePersonAreAllowed() throws Exception {
        jdbc.update("INSERT INTO buddy_demand(id, user_id, scene, status, deleted) VALUES (2, 2, '羽毛球', 'OPEN', 0)");
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("NEEDS", 2L, 1L, null)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("NEEDS", 2L, 2L, null)))
                .andExpect(status().isOk());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM match_application", Integer.class));
    }

    @Test void acceptedApplicationDoesNotBlockReapplyFromAnotherEntry() throws Exception {
        mvc.perform(post("/api/match/applications").header("Authorization", "Bearer " + token(1))
                .contentType(MediaType.APPLICATION_JSON).content(body("PROFILE", 2L, null, null)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/match/applications/1/accept").header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isOk());
        // 已 ACCEPTED 不占 PENDING 唯一名额，对方发新状态后可从 STATUS 入口再次申请。
        JsonNode again = json.readTree(new String(mvc.perform(post("/api/match/applications")
                        .header("Authorization", "Bearer " + token(1))
                        .contentType(MediaType.APPLICATION_JSON).content(body("STATUS", 2L, null, "今晚")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals("STATUS", again.get("source").asText());
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM match_application", Integer.class));
        assertEquals("ACCEPTED", jdbc.queryForObject("SELECT status FROM match_application WHERE id=1", String.class));
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM match_application WHERE id=2", String.class));
    }
}
