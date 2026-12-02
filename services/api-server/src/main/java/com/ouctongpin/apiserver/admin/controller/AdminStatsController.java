package com.ouctongpin.apiserver.admin.controller;

import com.ouctongpin.apiserver.admin.dto.AdminStatsResponse;
import com.ouctongpin.apiserver.admin.service.AdminStatsService;
import com.ouctongpin.apiserver.common.Result;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Contract: GET /api/admin/stats -> { code, message, data: AdminStats }. */
@RestController
@RequestMapping("/api/admin")
public class AdminStatsController {
    @Autowired private AdminStatsService adminStatsService;

    @GetMapping("/stats")
    public Result<AdminStatsResponse> stats() {
        return Result.ok(adminStatsService.getStats());
    }
}
