package com.ouctongpin.apiserver.buddy.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.buddy.dto.BuddyCreateReq;
import com.ouctongpin.apiserver.buddy.dto.BuddyQueryReq;
import com.ouctongpin.apiserver.buddy.dto.BuddyResponse;
import com.ouctongpin.apiserver.buddy.dto.NeedDetailResponse;
import com.ouctongpin.apiserver.buddy.dto.SquareItemResponse;
import com.ouctongpin.apiserver.buddy.entity.BuddyDemand;
import com.ouctongpin.apiserver.buddy.mapper.BuddyDemandMapper;
import com.ouctongpin.apiserver.auth.entity.User;
import com.ouctongpin.apiserver.auth.mapper.UserMapper;
import com.ouctongpin.apiserver.moderation.ModerationClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** US-10 publishing. Listing/filtering/sorting is V1.0 #12 and intentionally absent. */
@Service
public class BuddyService {

    static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Autowired private BuddyDemandMapper buddyMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private ModerationClient moderationClient;

    // 👇 新增 Redis 和 ObjectMapper 注入，供广场查询使用
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private ObjectMapper objectMapper;

    @org.springframework.transaction.annotation.Transactional
    public BuddyResponse createNeed(Long userId, BuddyCreateReq req) {
        // Audit before any database write. HIGH hits -> 422, unavailable dependency -> 503.
        String text = req.getScene() + " " + (req.getRemark() == null ? "" : req.getRemark());
        moderationClient.requireAllowed(text);

        BuddyDemand demand = new BuddyDemand();
        demand.setUserId(userId);
        demand.setScene(req.getScene());
        demand.setEventTime(parseEventTime(req.getTime()));
        demand.setLocationAddress(req.getLocation().getAddress());
        demand.setLatitude(req.getLocation().getLat());
        demand.setLongitude(req.getLocation().getLng());
        demand.setSkillTags(toJson(req.getSkillTags()));
        demand.setRemark(req.getRemark());
        demand.setStatus("OPEN");
        demand.setCreatedAt(LocalDateTime.now(ZoneOffset.ofHours(8)));
        demand.setDeleted(0);
        buddyMapper.insert(demand);
        // 新需求必须立即出现在广场：清掉分页/坐标组合的旧缓存，避免 60 秒内返回空列表。
        invalidateSquareCache();

        BuddyResponse response = new BuddyResponse();
        response.setId(String.valueOf(demand.getId()));
        response.setScene(demand.getScene());
        response.setStatus(demand.getStatus());
        return response;
    }

    /** 发布需求后清理广场的全部缓存键；缓存未建立时（如测试环境）直接跳过。 */
    private void invalidateSquareCache() {
        Set<String> keys = redisTemplate.keys("square:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    /** Accepts UTC ("...Z"), offset ("...+08:00") and local ISO date-time, stores Beijing time. */
    static LocalDateTime parseEventTime(String raw) {
        try {
            if (raw.endsWith("Z") || raw.matches(".*[+-]\\d{2}:\\d{2}$")) {
                return OffsetDateTime.parse(raw).atZoneSameInstant(BEIJING).toLocalDateTime();
            }
            return LocalDateTime.parse(raw);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "time 必须是 ISO-8601 时间");
        }
    }

    /**
     * US-11 时间筛选：把 timeWindow 语义窗与 timeFrom/timeTo 明确边界归一成 [from, to]。
     * 无时间条件返回 [null, null]；明确边界优先于语义窗；from>to 视为参数非法。
     */
    private static LocalDateTime[] resolveTimeRange(BuddyQueryReq req) {
        LocalDateTime from = null;
        LocalDateTime to = null;
        LocalDate today = LocalDate.now(BEIJING);

        String window = req.getTimeWindow() == null ? "" : req.getTimeWindow().trim().toUpperCase();
        switch (window) {
            case "":
            case "ALL":
                break;
            case "TODAY":
                from = today.atStartOfDay();
                to = today.atTime(LocalTime.MAX);
                break;
            case "TOMORROW":
                from = today.plusDays(1).atStartOfDay();
                to = today.plusDays(1).atTime(LocalTime.MAX);
                break;
            case "THIS_WEEK":
                from = today.with(DayOfWeek.MONDAY).atStartOfDay();
                to = today.with(DayOfWeek.SUNDAY).atTime(LocalTime.MAX);
                break;
            case "WEEKEND":
                from = today.with(DayOfWeek.SATURDAY).atStartOfDay();
                to = today.with(DayOfWeek.SUNDAY).atTime(LocalTime.MAX);
                break;
            default:
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "timeWindow 只能是 TODAY / TOMORROW / THIS_WEEK / WEEKEND / ALL");
        }

        // 明确边界优先：给了 timeFrom/timeTo 就覆盖语义窗对应的一侧。
        if (req.getTimeFrom() != null && !req.getTimeFrom().isBlank()) {
            from = parseBoundary(req.getTimeFrom(), true);
        }
        if (req.getTimeTo() != null && !req.getTimeTo().isBlank()) {
            to = parseBoundary(req.getTimeTo(), false);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "timeFrom 不能晚于 timeTo");
        }
        return new LocalDateTime[]{from, to};
    }

    /** 时间边界兼容纯日期（2026-11-28）与 ISO date-time；纯日期按下界 00:00 / 上界 23:59:59 展开。 */
    private static LocalDateTime parseBoundary(String raw, boolean lower) {
        String value = raw.trim();
        try {
            if (value.matches("\\d{4}-\\d{2}-\\d{2}")) {
                LocalDate d = LocalDate.parse(value);
                return lower ? d.atStartOfDay() : d.atTime(LocalTime.MAX);
            }
            return parseEventTime(value);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "timeFrom/timeTo 必须是 ISO-8601 date 或 date-time");
        }
    }

    /** 缓存 key 里对可选字符串参数做 URL-safe Base64，避免分隔符与中文引发 key 碰撞。 */
    private static String b64(String value) {
        if (value == null || value.isBlank()) return "-";
        return java.util.Base64.getUrlEncoder().encodeToString(value.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String toJson(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(tags);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "skillTags 格式不合法");
        }
    }

    /**
     * US-12 需求详情：只能看未删除且仍开放的需求。
     * 展示字段与广场卡片同源派生；发布人只暴露昵称/头像与申请所需的 userId，
     * 学号、手机号等认证信息一律不出现在响应里。
     */
    public NeedDetailResponse getNeedDetail(long id, BigDecimal myLongitude, BigDecimal myLatitude) {
        if (id <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需求 id 不合法");
        }
        BuddyDemand demand = buddyMapper.selectById(id);
        if (demand == null || !Integer.valueOf(0).equals(demand.getDeleted())
            || !"OPEN".equals(demand.getStatus())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "需求不存在或已关闭");
        }

        BuddyQueryReq query = new BuddyQueryReq();
        query.setMyLongitude(myLongitude);
        query.setMyLatitude(myLatitude);
        NeedDetailResponse detail = toNeedDetail(demand, query);

        NeedDetailResponse.Publisher publisher = new NeedDetailResponse.Publisher();
        // 即使发布人账号数据异常，也返回需求上的归属 id，前端才能继续发起申请。
        publisher.setUserId(demand.getUserId() == null ? null : String.valueOf(demand.getUserId()));
        User user = demand.getUserId() == null ? null : userMapper.selectById(demand.getUserId());
        if (user != null && Integer.valueOf(0).equals(user.getDeleted())) {
            publisher.setNickname(user.getNickname() == null || user.getNickname().isBlank()
                ? "同校同学" : user.getNickname());
            publisher.setAvatar(user.getAvatar());
        } else {
            publisher.setNickname("同校同学");
        }
        detail.setPublisher(publisher);
        return detail;
    }

    private NeedDetailResponse toNeedDetail(BuddyDemand d, BuddyQueryReq req) {
        NeedDetailResponse r = new NeedDetailResponse();
        String scene = d.getScene() == null ? "" : d.getScene();

        r.setId(String.valueOf(d.getId()));
        r.setTitle(scene.isEmpty() ? "搭子需求" : scene);
        r.setDescription(d.getRemark() == null ? "" : d.getRemark());
        r.setCategory(inferCategory(scene));
        r.setScene(scene);
        r.setTime(d.getEventTime() == null
            ? "时间待定"
            : d.getEventTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
        r.setLocation(d.getLocationAddress() == null ? "地点待定" : d.getLocationAddress());
        r.setTags(parseTags(d.getSkillTags()));
        r.setDistance(distanceKm(req, d));
        r.setPublishTime(d.getCreatedAt() == null ? null : d.getCreatedAt().toString());
        r.setPublishText(relativeTime(d.getCreatedAt()));
        r.setStatus(d.getStatus());
        return r;
    }

    public List<SquareItemResponse> getSquareList(BuddyQueryReq req) {
        // 先把时间筛选归一化成闭区间；非法组合直接抛 400，不进缓存也不查库。
        LocalDateTime[] timeRange = resolveTimeRange(req);

        // 缓存 key 必须包含所有影响结果的查询参数，否则不同 radius/size/时间窗会串用同一份结果。
        // 基础段保持与历史一致（square:cursor:lng:lat:radius:size），keyword/scene/时间按需追加。
        StringBuilder key = new StringBuilder("square:")
            .append(req.getCursorId()).append(':')
            .append(req.getMyLongitude()).append(':')
            .append(req.getMyLatitude()).append(':')
            .append(req.getRadius()).append(':')
            .append(req.getSize());
        if (req.getKeyword()!=null || req.getScene()!=null) {
            key.append(':').append(b64(req.getKeyword())).append(':').append(b64(req.getScene()));
        }
        if (timeRange[0] != null || timeRange[1] != null) {
            key.append(':')
                .append(timeRange[0] == null ? "-" : timeRange[0].toString()).append(':')
                .append(timeRange[1] == null ? "-" : timeRange[1].toString());
        }
        String cacheKey = key.toString();

        String cachedJson = redisTemplate.opsForValue().get(cacheKey);
        if (cachedJson != null) {
            try {
                return objectMapper.readValue(cachedJson,
                    objectMapper.getTypeFactory().constructCollectionType(List.class, SquareItemResponse.class));
            } catch (JsonProcessingException e) {
                // 缓存内容损坏时忽略缓存、回源查询，不让脏缓存影响结果。
                redisTemplate.delete(cacheKey);
            }
        }

        LambdaQueryWrapper<BuddyDemand> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(BuddyDemand::getStatus, "OPEN");
        wrapper.eq(BuddyDemand::getDeleted, 0);
        if (req.getScene()!=null && !req.getScene().isBlank()) wrapper.eq(BuddyDemand::getScene, req.getScene().trim());
        if (req.getKeyword()!=null && !req.getKeyword().isBlank()) {
            String keyword=req.getKeyword().trim();
            wrapper.and(q -> q.like(BuddyDemand::getScene,keyword).or().like(BuddyDemand::getRemark,keyword)
                .or().like(BuddyDemand::getLocationAddress,keyword));
        }

        // US-11 时间筛选：event_time 落在 [from, to] 闭区间内，命中 idx_need_status_time 组合索引。
        if (timeRange[0] != null) wrapper.ge(BuddyDemand::getEventTime, timeRange[0]);
        if (timeRange[1] != null) wrapper.le(BuddyDemand::getEventTime, timeRange[1]);

        if (req.getCursorId() != null && req.getCursorId() > 0) {
            wrapper.lt(BuddyDemand::getId, req.getCursorId());
        }

        if (req.getMyLongitude() != null && req.getMyLatitude() != null) {
            wrapper.apply("ST_Distance_Sphere(point(longitude, latitude), point({0}, {1})) <= {2}",
                req.getMyLongitude(), req.getMyLatitude(), req.getRadius());
        }

        wrapper.orderByDesc(BuddyDemand::getId).last("LIMIT " + req.getSize());
        List<BuddyDemand> demands = buddyMapper.selectList(wrapper);

        List<SquareItemResponse> responses = demands.stream()
            .map(d -> toSquareItem(d, req))
            .collect(Collectors.toList());

        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(responses),
                60, TimeUnit.SECONDS);
        } catch (JsonProcessingException e) {
            // 序列化失败不应影响本次查询结果，交由全局异常处理器兜底即可。
            throw new IllegalStateException("缓存序列化失败", e);
        }
        return responses;
    }

    /** Map persisted columns into the fields the mini-program card renders. */
    private SquareItemResponse toSquareItem(BuddyDemand d, BuddyQueryReq req) {
        SquareItemResponse r = new SquareItemResponse();
        String scene = d.getScene() == null ? "" : d.getScene();

        r.setId(String.valueOf(d.getId()));
        r.setScene(scene);
        r.setTitle(scene.isEmpty() ? "搭子需求" : scene);
        r.setDescription(d.getRemark() == null ? "" : d.getRemark());
        r.setCategory(inferCategory(scene));
        r.setTime(d.getEventTime() == null
            ? "时间待定"
            : d.getEventTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm")));
        r.setLocation(d.getLocationAddress() == null ? "地点待定" : d.getLocationAddress());
        r.setTags(parseTags(d.getSkillTags()));
        r.setDistance(distanceKm(req, d));
        r.setPublishTime(d.getCreatedAt() == null ? null : d.getCreatedAt().toString());
        r.setPublishText(relativeTime(d.getCreatedAt()));
        r.setStatus(d.getStatus());
        return r;
    }

    /** Category is derived from the free-text scene; the table has no category column. */
    private static String inferCategory(String scene) {
        if (scene.matches(".*(考研|学习|英语|编程|课程|考试|自习|算法|复习|高数|笔试).*")) {
            return "学习交流";
        }
        if (scene.matches(".*(运动|健身|羽毛球|休闲|桌游|摄影|散步|娱乐|游戏|兴趣).*")) {
            return "生活兴趣";
        }
        return "其他";
    }

    private List<String> parseTags(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> tags = objectMapper.readValue(json, new TypeReference<List<String>>() {});
            return tags == null ? List.of() : tags;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /** Haversine distance in km; null when either coordinate is unavailable. */
    private static Double distanceKm(BuddyQueryReq req, BuddyDemand d) {
        if (req.getMyLongitude() == null || req.getMyLatitude() == null
            || d.getLongitude() == null || d.getLatitude() == null) {
            return null;
        }
        double lat1 = Math.toRadians(req.getMyLatitude().doubleValue());
        double lat2 = Math.toRadians(d.getLatitude().doubleValue());
        double dLat = lat2 - lat1;
        double dLon = Math.toRadians(
            d.getLongitude().doubleValue() - req.getMyLongitude().doubleValue());
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
            + Math.cos(lat1) * Math.cos(lat2)
            * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return Math.round(6371.0 * c * 10) / 10.0;
    }

    private static String relativeTime(LocalDateTime createdAt) {
        if (createdAt == null) {
            return "发布时间未知";
        }
        long minutes = Duration.between(createdAt, LocalDateTime.now(BEIJING)).toMinutes();
        if (minutes < 1) return "刚刚发布";
        if (minutes < 60) return minutes + "分钟前";
        long hours = minutes / 60;
        if (hours < 24) return hours + "小时前";
        return (hours / 24) + "天前";
    }
}
