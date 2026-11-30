package com.ouctongpin.apiserver.match.controller;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.common.Result;
import com.ouctongpin.apiserver.match.dto.ApplyReq;
import com.ouctongpin.apiserver.match.dto.MatchApplicationView;
import com.ouctongpin.apiserver.match.service.MatchApplicationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.List;

/**
 * US-19：三入口申请统一收敛到本控制器。身份只从 verified JWT 取，请求体不接受 userId。
 */
@RestController
@RequestMapping("/api/match/applications")
public class MatchApplicationController {

    @Autowired private MatchApplicationService applicationService;

    @PostMapping
    public Result<MatchApplicationView> apply(@Valid @RequestBody ApplyReq req, Principal principal) {
        return Result.ok(applicationService.create(CallerIdentity.require(principal), req));
    }

    @GetMapping
    public Result<List<MatchApplicationView>> list(@RequestParam(defaultValue = "OUTBOUND") String role,
                                                   @RequestParam(required = false) String status,
                                                   Principal principal) {
        return Result.ok(applicationService.list(CallerIdentity.require(principal), role, status));
    }

    @PostMapping("/{id}/accept")
    public Result<MatchApplicationView> accept(@PathVariable long id, Principal principal) {
        return Result.ok(applicationService.accept(CallerIdentity.require(principal), id));
    }
}
