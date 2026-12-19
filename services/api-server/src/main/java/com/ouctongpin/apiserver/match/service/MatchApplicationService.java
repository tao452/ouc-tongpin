package com.ouctongpin.apiserver.match.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ouctongpin.apiserver.auth.entity.Auth;
import com.ouctongpin.apiserver.auth.entity.User;
import com.ouctongpin.apiserver.auth.mapper.AuthMapper;
import com.ouctongpin.apiserver.auth.mapper.UserMapper;
import com.ouctongpin.apiserver.buddy.entity.BuddyDemand;
import com.ouctongpin.apiserver.buddy.mapper.BuddyDemandMapper;
import com.ouctongpin.apiserver.match.dto.ApplyReq;
import com.ouctongpin.apiserver.match.dto.MatchApplicationView;
import com.ouctongpin.apiserver.match.entity.MatchApplication;
import com.ouctongpin.apiserver.match.mapper.MatchApplicationMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * US-19 申请成为搭子。三个入口共用同一张表和同一条「申请 → 对话 → 履约」链路。
 * 身份只从 JWT 传入；客户端不能自报 userId，也不能绕过学号认证。
 */
@Service
public class MatchApplicationService {

    private static final DateTimeFormatter TS = DateTimeFormatter.ISO_LOCAL_DATE_TIME;
    private static final Set<String> SOURCES = Set.of("PROFILE", "NEEDS", "STATUS");
    private static final Set<String> ROLES = Set.of("INBOUND", "OUTBOUND");

    @Autowired private MatchApplicationMapper applicationMapper;
    @Autowired private BuddyDemandMapper buddyMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private AuthMapper authMapper;
    @Autowired(required=false) private com.ouctongpin.apiserver.companion.CompanionService companion;
    @Autowired(required=false) private com.ouctongpin.apiserver.moderation.ModerationClient moderation;

    @org.springframework.transaction.annotation.Transactional
    public MatchApplicationView create(long applicant, ApplyReq req) {
        if (req.getTargetUserId() == null || req.getTargetUserId() == applicant) {
            throw badRequest("不能向自己申请");
        }
        String source = req.getSource() == null ? "" : req.getSource().trim().toUpperCase();
        if (!SOURCES.contains(source)) {
            throw badRequest("申请来源只能是 PROFILE / NEEDS / STATUS");
        }
        requireVerified(applicant);
        if ("STATUS".equals(source) && companion != null) {
            if (companion.activeStatus(req.getTargetUserId()) == null)
                throw new ResponseStatusException(HttpStatus.GONE, "对方状态已到期，请从画像重新申请");
        }
        if (moderation != null && req.getContext() != null && !req.getContext().isBlank())
            moderation.requireAllowed(req.getContext());

        long demandId = req.getDemandId() == null ? 0L : req.getDemandId();
        if ("NEEDS".equals(source)) {
            if (demandId <= 0) {
                throw badRequest("从需求详情申请时必须带需求 id");
            }
            BuddyDemand demand = buddyMapper.selectById(demandId);
            if (demand == null || !Integer.valueOf(0).equals(demand.getDeleted())
                    || !"OPEN".equals(demand.getStatus())) {
                throw badRequest("需求不存在或已关闭");
            }
            if (!req.getTargetUserId().equals(demand.getUserId())) {
                throw badRequest("需求发布人与申请对象不一致");
            }
        } else {
            demandId = 0L; // 对人申请不挂需求，防止三个入口的数据互相污染
        }

        User target = userMapper.selectById(req.getTargetUserId());
        if (target == null || !Integer.valueOf(0).equals(target.getDeleted())) {
            throw badRequest("对方账号不可申请");
        }

        // 只拦「待处理」的重复申请：同一申请人 + 对方 + 需求（不区分 source，
        // PROFILE 与 STATUS 同属对人申请，demandId=0）已有 PENDING 时返回 409。
        // 已 ACCEPTED / REJECTED 的记录不占名额——对方发了新状态后可再次回应，
        // accept 时 ensureConversation 会复用同一对话，且互评按对话去重不刷分。
        Long dup = applicationMapper.selectCount(new LambdaQueryWrapper<MatchApplication>()
                .eq(MatchApplication::getApplicantUserId, applicant)
                .eq(MatchApplication::getTargetUserId, req.getTargetUserId())
                .eq(MatchApplication::getDemandId, demandId)
                .eq(MatchApplication::getStatus, "PENDING")
                .eq(MatchApplication::getDeleted, 0));
        if (dup != null && dup > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "你已经申请过，请勿重复提交");
        }
        // 申请分两类：PROFILE 是「对人」加好友/建搭子关系，一次就够，已成搭子拦 409；
        // STATUS（回应新状态）与 NEEDS（回应某条招募）是「对事/再约」，每次都是独立事件，
        // 即便双方已是搭子也允许再次申请——accept 时 ensureConversation 复用同一对话，
        // 互评按对话去重不刷分。
        if (companion != null && "PROFILE".equals(source)
                && companion.isBuddy(applicant, req.getTargetUserId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "你们已经是搭子，请直接去消息里对话");
        }

        MatchApplication entity = new MatchApplication();
        entity.setApplicantUserId(applicant);
        entity.setTargetUserId(req.getTargetUserId());
        entity.setSource(source);
        entity.setDemandId(demandId);
        entity.setStatus("PENDING");
        String context = req.getContext() == null ? "" : req.getContext().trim();
        entity.setContext("STATUS".equals(source) ? trim("回应你的状态" + (context.isEmpty() ? "" : "：" + context)) : context);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.ofHours(8));
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        entity.setDeleted(0);
        try {
            applicationMapper.insert(entity);
        } catch (DuplicateKeyException concurrent) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "你已经申请过，请勿重复提交");
        }
        return toView(entity, target.getNickname(), req.getTargetUserId());
    }

    /** role=INBOUND 看收到的申请，OUTBOUND 看我发出的申请。status 可选过滤。 */
    public List<MatchApplicationView> list(long userId, String role, String status) {
        String normalizedRole = role == null ? "OUTBOUND" : role.trim().toUpperCase();
        if (!ROLES.contains(normalizedRole)) {
            throw badRequest("role 只能是 INBOUND / OUTBOUND");
        }
        LambdaQueryWrapper<MatchApplication> wrapper = new LambdaQueryWrapper<MatchApplication>()
                .eq("INBOUND".equals(normalizedRole), MatchApplication::getTargetUserId, userId)
                .eq("OUTBOUND".equals(normalizedRole), MatchApplication::getApplicantUserId, userId)
                .eq(MatchApplication::getDeleted, 0);
        if (status != null && !status.isBlank()) {
            wrapper.eq(MatchApplication::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(MatchApplication::getId).last("LIMIT 100");
        List<MatchApplication> applications = applicationMapper.selectList(wrapper);
        if (applications.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> counterpartIds = applications.stream()
                .map(a -> "INBOUND".equals(normalizedRole) ? a.getApplicantUserId() : a.getTargetUserId())
                .collect(Collectors.toSet());
        Map<Long, User> users = userMapper.selectBatchIds(counterpartIds).stream()
                .collect(Collectors.toMap(User::getId, Function.identity()));
        return applications.stream().map(a -> {
            Long counterpartId = "INBOUND".equals(normalizedRole) ? a.getApplicantUserId() : a.getTargetUserId();
            User counterpart = users.get(counterpartId);
            return toView(a, counterpart == null ? null : counterpart.getNickname(), counterpartId);
        }).collect(Collectors.toList());
    }

    /** 只有申请对象本人能接受；重复接受返回 409，避免生成重复会话。 */
    @org.springframework.transaction.annotation.Transactional
    public MatchApplicationView accept(long userId, long applicationId) {
        MatchApplication entity = applicationMapper.selectById(applicationId);
        if (entity == null || !Integer.valueOf(0).equals(entity.getDeleted())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "申请不存在");
        }
        if (!Long.valueOf(userId).equals(entity.getTargetUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有申请对象可以接受");
        }
        if (!"PENDING".equals(entity.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "申请已处理，不能重复接受");
        }
        entity.setStatus("ACCEPTED");
        entity.setUpdatedAt(LocalDateTime.now(ZoneOffset.ofHours(8)));
        int changed = applicationMapper.update(entity, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<MatchApplication>()
            .eq(MatchApplication::getId, applicationId).eq(MatchApplication::getStatus, "PENDING").eq(MatchApplication::getDeleted, 0));
        if (changed != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "申请已处理，不能重复接受");
        if (companion != null) companion.ensureConversation(entity.getApplicantUserId(), entity.getTargetUserId());
        User applicant = userMapper.selectById(entity.getApplicantUserId());
        return toView(entity, applicant == null ? null : applicant.getNickname(), entity.getApplicantUserId());
    }

    private void requireVerified(long userId) {
        Auth auth = authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getUserId, userId));
        boolean verified = auth != null && Boolean.TRUE.equals(auth.getVerified());
        boolean boundStudentNo = auth != null && auth.getStudentNo() != null
                && !auth.getStudentNo().isBlank();
        // 两条认证路径任一成功即可：CAS 登录成功(verified) 或 旧学号认证(student_no)。
        if (!verified && !boundStudentNo) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请先完成学号认证");
        }
    }

    private MatchApplicationView toView(MatchApplication entity, String counterpartNickname, Long counterpartUserId) {
        MatchApplicationView view = new MatchApplicationView();
        view.setId(entity.getId());
        view.setApplicantUserId(entity.getApplicantUserId());
        view.setTargetUserId(entity.getTargetUserId());
        view.setSource(entity.getSource());
        view.setDemandId(entity.getDemandId() == null || entity.getDemandId() == 0L ? null : entity.getDemandId());
        view.setStatus(entity.getStatus());
        view.setContext(entity.getContext());
        view.setCounterpartUserId(counterpartUserId);
        view.setCounterpartNickname(counterpartNickname);
        view.setCreatedAt(entity.getCreatedAt() == null ? null : TS.format(entity.getCreatedAt()));
        return view;
    }

    private static String trim(String value) {
        return value == null ? "" : value.substring(0, Math.min(value.length(), 200));
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
