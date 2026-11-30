package com.ouctongpin.apiserver.match;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.auth.controller.AuthController;
import com.ouctongpin.apiserver.auth.service.*;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.match.controller.MatchController;
import com.ouctongpin.apiserver.match.service.MatchService;
import com.ouctongpin.apiserver.moderation.ModerationClient;
import com.ouctongpin.apiserver.privacy.AnonymousIdGenerator;
import com.ouctongpin.apiserver.user.controller.UserProfileController;
import com.ouctongpin.apiserver.user.service.UserProfileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 首页一键匹配 HTTP 集成：真实查库、契合度排序、身份只认 token。 */
@SpringBootTest(classes = MatchRecommendationHttpTest.TestApplication.class, properties = {
        "spring.datasource.url=jdbc:h2:mem:match-reco;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.sql.init.mode=never",
        "jwt.secret=match-reco-test-key-not-for-production-1234567890",
        "auth.wechat.mock-enabled=true", "spring.main.banner-mode=off"
})
@AutoConfigureMockMvc
class MatchRecommendationHttpTest {

    @Configuration @EnableAutoConfiguration
    @MapperScan("com.ouctongpin.apiserver.**.mapper")
    @Import({SecurityConfig.class, JwtUtil.class, WeChatSessionClient.class, IdentityRegistration.class,
            AuthService.class, AuthController.class, UserProfileService.class, UserProfileController.class,
            MatchService.class, MatchController.class, GlobalExceptionHandler.class})
    static class TestApplication {
        @Bean AnonymousIdGenerator aliases() {
            return new AnonymousIdGenerator("match-reco-alias-test-key-not-for-production-123");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired JwtUtil jwt;
    @MockBean ModerationClient moderation;

    @BeforeEach void prepare() {
        jdbc.execute("DROP ALL OBJECTS");
        new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"))
                .execute(Objects.requireNonNull(jdbc.getDataSource()));
        when(moderation.requireAllowed(anyString())).thenAnswer(inv ->
                new ModerationClient.Result(true, inv.getArgument(0), List.of()));
    }

    /** 通过 mock 登录创建用户并拿 token（filter 会校验用户真实存在）。 */
    private String login(String code) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content(json.writeValueAsString(java.util.Map.of("code", code))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("token").asText();
    }

    private void putProfile(String token, String body) throws Exception {
        mvc.perform(put("/api/user/profile").header("Authorization", "Bearer " + token)
                        .contentType("application/json").content(body))
                .andExpect(status().isOk());
    }

    private ResultActions recommend(String token, String body) throws Exception {
        return mvc.perform(post("/api/match/recommendations")
                .header("Authorization", "Bearer " + token)
                .contentType("application/json").content(body));
    }

    @Test void anonymousRequestIsRejected() throws Exception {
        recommend("", "{}").andExpect(status().isUnauthorized());
    }

    @Test void recommendsPeopleNotDemandsWithScoreAndBreakdown() throws Exception {
        String me = login("match-me");
        String tokenA = login("match-a");
        String tokenB = login("match-b");
        // 我：兴趣[篮球,电影]，想找[篮球]
        putProfile(me, """
                {"nickname":"我","bio":"喜欢运动","interestTags":["篮球","电影"],
                 "wantTags":["篮球"]}
                """);
        // A：兴趣[篮球,电影] -> 契合度高
        putProfile(tokenA, """
                {"nickname":"A","bio":"爱打球","interestTags":["篮球","电影"]}
                """);
        // B：兴趣[钢琴]，雷点[篮球] -> 契合度低（雷点冲突）
        putProfile(tokenB, """
                {"nickname":"B","bio":"爱弹琴","interestTags":["钢琴"],"tabooTags":["篮球"]}
                """);

        String body = recommend(me, "{\"scene\":\"篮球\",\"size\":10}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode root = json.readTree(body);
        assertEquals(0, root.get("code").asInt());
        JsonNode data = root.get("data");
        assertTrue(data.isArray());
        assertEquals(2, data.size(), "只推有画像的其他用户");

        JsonNode a = data.get(0);
        assertEquals("A", a.get("nickname").asText());
        assertTrue(a.get("score").asInt() > data.get(1).get("score").asInt(),
                "兴趣+想找命中者排在雷点冲突者前面");
        assertTrue(a.has("sharedInterests"));
        assertTrue(a.has("wantHits"));
        assertTrue(a.has("score"));
        assertTrue(a.get("distanceKm").isNull(), "无坐标时距离为 null，不报错");
    }

    @Test void selfIsExcludedFromRecommendations() throws Exception {
        String me = login("match-solo");
        login("match-other"); // 另一个用户作为候选
        putProfile(me, "{\"nickname\":\"我自己\",\"interestTags\":[\"篮球\"]}");

        String body = recommend(me, "{\"size\":10}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(body).get("data");
        for (JsonNode item : data) {
            assertNotEquals("我自己", item.get("nickname").asText(), "不能把自己推荐给自己");
        }
        assertEquals(1, data.size(), "只推荐另一个用户");
    }

    @Test void invalidCoordinatesAreRejectedWithoutQuery() throws Exception {
        String me = login("match-badcoord");
        putProfile(me, "{\"nickname\":\"我\"}");
        recommend(me, "{\"myLatitude\":120}")
                .andExpect(status().isBadRequest());
    }
}
