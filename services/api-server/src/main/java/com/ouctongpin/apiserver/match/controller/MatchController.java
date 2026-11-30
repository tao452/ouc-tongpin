package com.ouctongpin.apiserver.match.controller;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.common.Result;
import com.ouctongpin.apiserver.match.dto.RecommendReq;
import com.ouctongpin.apiserver.match.dto.RecommendationItem;
import com.ouctongpin.apiserver.match.service.MatchService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;

/**
 * 首页一键匹配（US-12/US-15）：按画像契合度推人，不推需求帖。
 * 身份只从 verified JWT 取，请求体不接受 userId。
 */
@RestController
@RequestMapping("/api/match")
public class MatchController {

    @Autowired private MatchService matchService;

    @PostMapping("/recommendations")
    public Result<List<RecommendationItem>> recommend(@Valid @RequestBody RecommendReq req,
                                                      Principal principal) {
        return Result.ok(matchService.recommend(CallerIdentity.require(principal), req));
    }
}
