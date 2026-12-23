package com.ouctongpin.apiserver.buddy.controller;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ouctongpin.apiserver.auth.entity.Auth;
import com.ouctongpin.apiserver.auth.mapper.AuthMapper;
import com.ouctongpin.apiserver.auth.service.CampusVerification;
import org.springframework.web.server.ResponseStatusException;
import com.ouctongpin.apiserver.buddy.dto.BuddyCreateReq;
import com.ouctongpin.apiserver.buddy.dto.BuddyQueryReq;
import com.ouctongpin.apiserver.buddy.dto.BuddyResponse;
import com.ouctongpin.apiserver.buddy.dto.NeedDetailResponse;
import com.ouctongpin.apiserver.buddy.dto.SquareItemResponse;
import com.ouctongpin.apiserver.buddy.service.BuddyService;
import com.ouctongpin.apiserver.common.Result;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.List;

/** Contract: POST /api/match/needs -> 201 { id: string, scene, status: "OPEN" }. */
@RestController
@RequestMapping("/api/match")
public class BuddyController {

    @Autowired private BuddyService buddyService;
    @Autowired private AuthMapper authMapper;

    // 1. 团队原本的发布接口 (严格 201 契约)
    @PostMapping("/needs")
    @ResponseStatus(HttpStatus.CREATED)
    public BuddyResponse create(@Valid @RequestBody BuddyCreateReq req, Principal principal) {
        long userId = CallerIdentity.require(principal);
        Auth auth = authMapper.selectOne(new LambdaQueryWrapper<Auth>().eq(Auth::getUserId, userId));
        if (!CampusVerification.isVerified(auth)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "发布需求前请先完成校内身份认证");
        }
        return buddyService.createNeed(userId, req);
    }

    // 2. 广场查询接口 (US-11). 异常交给 GlobalExceptionHandler 统一兜底，
    //    不把内部异常明细回显给客户端。
    @PostMapping("/needs/square")
    public Result<List<SquareItemResponse>> getSquareList(@Valid @RequestBody BuddyQueryReq req) {
        return Result.ok(buddyService.getSquareList(req));
    }

    // 3. 单条需求详情 (US-12). 列表卡片点进来必须有真实内容并可发起申请。
    //    坐标可选，只为复用广场的距离展示口径；绝不从请求体接收 userId。
    @GetMapping("/needs/{id}")
    public Result<NeedDetailResponse> getNeedDetail(@PathVariable Long id,
            @RequestParam(required = false) BigDecimal myLongitude,
            @RequestParam(required = false) BigDecimal myLatitude) {
        return Result.ok(buddyService.getNeedDetail(id, myLongitude, myLatitude));
    }
}
