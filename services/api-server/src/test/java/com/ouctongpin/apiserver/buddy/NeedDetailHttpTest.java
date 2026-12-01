package com.ouctongpin.apiserver.buddy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.auth.service.*;
import com.ouctongpin.apiserver.buddy.controller.BuddyController;
import com.ouctongpin.apiserver.buddy.service.BuddyService;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.moderation.ModerationClient;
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
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** US-12: square cards must open a real detail page with a valid application target. */
@SpringBootTest(classes = NeedDetailHttpTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:need-detail;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.sql.init.mode=never",
        "jwt.secret=need-detail-test-key-not-for-production-1234567890",
        "auth.wechat.mock-enabled=true", "spring.main.banner-mode=off",
        "admin.allowed-user-ids="
})
@AutoConfigureMockMvc
class NeedDetailHttpTest {

    @Configuration @EnableAutoConfiguration
    @MapperScan("com.ouctongpin.apiserver.**.mapper")
    @Import({SecurityConfig.class, JwtUtil.class, WeChatSessionClient.class, IdentityRegistration.class,
            AuthService.class, BuddyService.class, BuddyController.class, GlobalExceptionHandler.class})
    static class TestApplication {
        @Bean AnonymousIdGenerator aliases() {
            return new AnonymousIdGenerator("need-detail-alias-test-key-not-for-production-123");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtUtil jwt;
    @MockBean StringRedisTemplate redis;
    @MockBean ValueOperations<String, String> valueOps;
    @MockBean ModerationClient moderationClient;

    @BeforeEach void prepare() {
        when(redis.opsForValue()).thenReturn(valueOps);
        jdbc.execute("DROP ALL OBJECTS");
        new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"))
                .execute(Objects.requireNonNull(jdbc.getDataSource()));
        jdbc.update("INSERT INTO users(id, nickname, avatar, deleted) VALUES (1, '小海', 'https://cdn.test/a.png', 0)");
        jdbc.update("INSERT INTO users(id, nickname, deleted) VALUES (2, '访客', 0)");
        jdbc.update("INSERT INTO buddy_demand(id, user_id, scene, event_time, location_address, "
                + "latitude, longitude, skill_tags, remark, status, created_at, deleted) "
                + "VALUES (1, 1, '羽毛球', '2026-12-05 19:00:00', '崂山校区体育馆', "
                + "36.16, 120.40, '[\"羽毛球\",\"新手友好\"]', '找人双打', 'OPEN', "
                + "'2026-11-30 10:00:00', 0)");
    }

    private String token(long id) { return jwt.generateToken(id); }

    private JsonNode detail() throws Exception {
        return json.readTree(new String(mvc.perform(get("/api/match/needs/1")
                        .header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
    }

    @Test void detailReturnsDerivedFieldsAndPublisher() throws Exception {
        JsonNode data = detail();
        assertEquals("1", data.get("id").asText());
        assertEquals("羽毛球", data.get("title").asText());
        assertEquals("找人双打", data.get("description").asText());
        assertEquals("生活兴趣", data.get("category").asText());
        assertEquals("崂山校区体育馆", data.get("location").asText());
        assertEquals("OPEN", data.get("status").asText());
        assertEquals(2, data.get("tags").size());
        assertEquals(1, data.get("peopleCount").asInt());
        assertTrue(data.get("distance").isNull());

        JsonNode publisher = data.get("publisher");
        assertEquals("1", publisher.get("userId").asText());
        assertEquals("小海", publisher.get("nickname").asText());
        assertEquals("https://cdn.test/a.png", publisher.get("avatar").asText());
        assertNull(publisher.get("studentNo"), "详情不能暴露学号");
    }

    @Test void closedOrDeletedDemandIsNotFound() throws Exception {
        jdbc.update("UPDATE buddy_demand SET status='CLOSED' WHERE id=1");
        mvc.perform(get("/api/match/needs/1").header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("需求不存在或已关闭"));
        jdbc.update("UPDATE buddy_demand SET status='OPEN', deleted=1 WHERE id=1");
        mvc.perform(get("/api/match/needs/1").header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isNotFound());
    }

    @Test void missingDemandInvalidIdAndUnauthenticatedAreRejected() throws Exception {
        mvc.perform(get("/api/match/needs/999").header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/match/needs/abc").header("Authorization", "Bearer " + token(2)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请求参数格式不合法"));
        mvc.perform(get("/api/match/needs/1"))
                .andExpect(status().isUnauthorized());
    }

    @Test void detailAndSquareShareSameDerivedFields() throws Exception {
        JsonNode detail = detail();
        JsonNode square = json.readTree(new String(mvc.perform(post("/api/match/needs/square")
                        .header("Authorization", "Bearer " + token(2))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray(), StandardCharsets.UTF_8)).get("data");
        assertEquals(1, square.size());
        JsonNode item = square.get(0);
        for (String field : new String[]{"id", "title", "description", "category", "scene", "time",
                "location", "status", "publishText"}) {
            assertEquals(item.get(field).asText(), detail.get(field).asText(), "字段 " + field + " 口径不一致");
        }
        assertEquals(item.get("tags").toString(), detail.get("tags").toString());
    }

    private JsonNode square(String query) throws Exception {
        return json.readTree(mvc.perform(post("/api/match/needs/square")
                .header("Authorization", "Bearer " + token(2))
                .contentType(MediaType.APPLICATION_JSON).content(query))
                .andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).get("data");
    }

    @Test void searchFiltersBeforePaginationAndExcludesHiddenNeeds() throws Exception {
        jdbc.update("INSERT INTO buddy_demand(id,user_id,scene,remark,status,deleted) VALUES (2,1,'自习','图书馆一起复习','OPEN',0)");
        assertEquals(1, square("{\"keyword\":\"双打\",\"size\":1}").get(0).get("id").asInt(),
                "关键词必须在服务端分页前过滤，不能只搜索当前页");
        assertEquals(1, square("{\"keyword\":\"体育馆\"}").size());
        assertEquals(2, square("{\"scene\":\"自习\"}").get(0).get("id").asInt());
        assertEquals(0, square("{\"keyword\":\"双打\",\"scene\":\"自习\"}").size());
        jdbc.update("UPDATE buddy_demand SET deleted=1 WHERE id=1");
        assertEquals(0, square("{\"keyword\":\"双打\"}").size(), "后台下架后不得继续展示");
    }
}
