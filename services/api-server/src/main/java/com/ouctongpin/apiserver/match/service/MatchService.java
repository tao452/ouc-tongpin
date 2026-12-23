package com.ouctongpin.apiserver.match.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ouctongpin.apiserver.auth.entity.User;
import com.ouctongpin.apiserver.auth.mapper.UserMapper;
import com.ouctongpin.apiserver.auth.service.CampusVerification;
import com.ouctongpin.apiserver.buddy.entity.BuddyDemand;
import com.ouctongpin.apiserver.buddy.mapper.BuddyDemandMapper;
import com.ouctongpin.apiserver.match.dto.RecommendationItem;
import com.ouctongpin.apiserver.match.dto.RecommendReq;
import com.ouctongpin.apiserver.match.dto.ScoreBreakdown;
import com.ouctongpin.apiserver.user.entity.UserProfile;
import com.ouctongpin.apiserver.user.entity.UserTag;
import com.ouctongpin.apiserver.user.mapper.UserProfileMapper;
import com.ouctongpin.apiserver.user.mapper.UserTagMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 首页一键匹配：按稳定画像标签算契合度，推人不推帖（US-12 欠账）。
 * 候选集为已填画像的在校用户（排除自己与已删除），情绪 / 状态不参与计算。
 */
@Service
public class MatchService {

    @Autowired private UserMapper users;
    @Autowired private UserProfileMapper profiles;
    @Autowired private UserTagMapper tags;
    @Autowired private BuddyDemandMapper demands;
    @Autowired(required = false) private com.ouctongpin.apiserver.companion.CompanionService companion;

    /** 已有搭子关系的用户对：这类人不再出现在首页推荐池，直接去「我的搭子」对话。 */
    private java.util.Set<Long> buddyIdsOf(Long userId) {
        return companion == null || userId == null ? java.util.Set.of() : companion.buddyIds(userId);
    }

    /** 返回按契合度降序的推荐列表；无候选 / 未填画像时返回空列表，不报错。 */
    public List<RecommendationItem> recommend(Long myId, RecommendReq req) {
        // 我的三栏画像
        TagBundle mine = loadBundle(myId);

        // 一次性加载候选画像与标签，避免逐人查询（N+1）
        Map<Long, UserProfile> profileByUser = loadProfiles();
        Map<Long, TagBundle> bundleByUser = loadAllBundles();
        Map<Long, double[]> coordByUser = loadLatestCoordinates();
        Set<Long> existingBuddies = buddyIdsOf(myId);

        List<RecommendationItem> result = new ArrayList<>();
        for (User candidate : users.selectList(new LambdaQueryWrapper<User>()
                .ne(User::getId, myId).eq(User::getDeleted, 0)
                .inSql(User::getId, "SELECT user_id FROM auth WHERE " + CampusVerification.SQL))) {
            // 已是搭子的人不再推荐，去「消息 → 我的搭子」继续对话。
            if (existingBuddies.contains(candidate.getId())) continue;
            if (req.getExcludeUserIds() != null && req.getExcludeUserIds().contains(candidate.getId())) continue;
            UserProfile profile = profileByUser.get(candidate.getId());
            // 只推荐已填画像（有昵称或简介）的用户，避免空卡
            if (profile == null || (isBlank(profile.getNickname()) && isBlank(profile.getBio()))) {
                continue;
            }
            TagBundle other = bundleByUser.getOrDefault(candidate.getId(), new TagBundle());

            Double distanceKm = haversine(req.getMyLatitude(), req.getMyLongitude(),
                    coordByUser.get(candidate.getId()));
            ScoreBreakdown b = MatchScorer.score(
                    mine.getInterests(), mine.getTaboos(), mine.getWants(),
                    other.getInterests(), other.getTaboos(), other.getWants(),
                    distanceKm);

            RecommendationItem item = new RecommendationItem();
            item.setUserId(candidate.getId());
            item.setNickname(profile.getNickname());
            item.setAvatarUrl(profile.getAvatar());
            item.setBio(profile.getBio());
            item.setInterestTags(other.getInterests());
            item.setTabooTags(other.getTaboos());
            item.setWantTags(other.getWants());
            ScenePreference.Result preference = ScenePreference.apply(b.getScore(), req.getScene(),
                    other.getInterests(), other.getWants());
            if (req.isSceneOnly() && !preference.scene().isEmpty() && preference.matchedTags().isEmpty()) continue;
            // 雷点软扣：分数照常叠加场景偏好，compatible=false 只用于提示与排序沉底。
            boolean compatible = b.isCompatible();
            item.setScore(preference.score());
            item.setProfileScore(b.getScore());
            item.setActivityOnly(mine.getInterests().isEmpty() && mine.getWants().isEmpty());
            item.setSelectedScene(preference.scene());
            item.setSceneMatched(!preference.matchedTags().isEmpty());
            item.setSceneMatchTags(preference.matchedTags());
            String scoreReason = preference.scene().isEmpty() ? "根据双方画像匹配"
                    : preference.matchedTags().isEmpty() ? "画像中暂未填写" + preference.scene() + "相关偏好"
                    : "同样喜欢：" + String.join("、", preference.matchedTags());
            if (item.isActivityOnly()) {
                scoreReason = preference.scene().isEmpty() ? "来自校内推荐，试试选择活动偏好"
                        : preference.matchedTags().isEmpty() ? "其他校内同学"
                        : "活动偏好相符：" + String.join("、", preference.matchedTags());
            }
            item.setReason(compatible ? scoreReason
                    : "雷点冲突：" + String.join("、", b.getBlockedTags()) + "，已扣分请谨慎选择");
            item.setDistanceKm(b.getDistanceKm());
            item.setSharedInterests(b.getSharedInterests());
            item.setWantHits(b.getWantHits());
            item.setTabooHits(b.getTabooHits());
            item.setCompatible(compatible);
            item.setBlockedTags(b.getBlockedTags());
            result.add(item);
        }

        // 可推荐的排前，雷点命中的沉底；各自再按契合度、userId 稳定排序。
        result.sort(Comparator.comparing(RecommendationItem::getCompatible).reversed()
                .thenComparing(Comparator.comparingInt(RecommendationItem::getScore).reversed())
                .thenComparing(RecommendationItem::getUserId));
        int size = req.getSize() == null ? 10 : req.getSize();
        return result.size() <= size ? result : new ArrayList<>(result.subList(0, size));
    }

    private TagBundle loadBundle(Long userId) {
        TagBundle b = new TagBundle();
        for (UserTag t : tags.selectList(new LambdaQueryWrapper<UserTag>()
                .eq(UserTag::getUserId, userId))) {
            b.add(t.getTagType(), t.getTagName());
        }
        return b;
    }

    private Map<Long, TagBundle> loadAllBundles() {
        Map<Long, TagBundle> map = new HashMap<>();
        for (UserTag t : tags.selectList(null)) {
            map.computeIfAbsent(t.getUserId(), k -> new TagBundle())
                    .add(t.getTagType(), t.getTagName());
        }
        return map;
    }

    private Map<Long, UserProfile> loadProfiles() {
        Map<Long, UserProfile> map = new LinkedHashMap<>();
        for (UserProfile p : profiles.selectList(null)) {
            map.put(p.getId(), p);
        }
        return map;
    }

    /** 每个用户最近一条需求的经纬度；无坐标或不发布需求的用户不参与距离加分。 */
    private Map<Long, double[]> loadLatestCoordinates() {
        Map<Long, double[]> map = new HashMap<>();
        List<BuddyDemand> all = demands.selectList(new LambdaQueryWrapper<BuddyDemand>()
                .eq(BuddyDemand::getDeleted, 0).orderByDesc(BuddyDemand::getId));
        for (BuddyDemand d : all) {
            if (d.getLatitude() != null && d.getLongitude() != null && !map.containsKey(d.getUserId())) {
                map.put(d.getUserId(), new double[]{
                        d.getLatitude().doubleValue(), d.getLongitude().doubleValue()});
            }
        }
        return map;
    }

    private static Double haversine(Double myLat, Double myLng, double[] other) {
        if (myLat == null || myLng == null || other == null) return null;
        double lat1 = Math.toRadians(myLat);
        double lat2 = Math.toRadians(other[0]);
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(other[1] - myLng);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return Math.round(6371.0 * c * 10) / 10.0;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** user_tag 按类型分组的内存视图。 */
    private static class TagBundle {
        private final List<String> interests = new ArrayList<>();
        private final List<String> taboos = new ArrayList<>();
        private final List<String> wants = new ArrayList<>();

        void add(String type, String name) {
            if (name == null) return;
            if ("INTEREST".equals(type)) interests.add(name);
            else if ("TABOO".equals(type)) taboos.add(name);
            else if ("WANT".equals(type)) wants.add(name);
        }

        List<String> getInterests() { return interests; }
        List<String> getTaboos() { return taboos; }
        List<String> getWants() { return wants; }
    }
}
