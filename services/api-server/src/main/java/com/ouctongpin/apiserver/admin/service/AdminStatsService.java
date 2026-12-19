package com.ouctongpin.apiserver.admin.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ouctongpin.apiserver.admin.dto.AdminStatsResponse;
import com.ouctongpin.apiserver.auth.entity.Auth;
import com.ouctongpin.apiserver.auth.entity.User;
import com.ouctongpin.apiserver.auth.mapper.AuthMapper;
import com.ouctongpin.apiserver.auth.mapper.UserMapper;
import com.ouctongpin.apiserver.buddy.entity.BuddyDemand;
import com.ouctongpin.apiserver.buddy.mapper.BuddyDemandMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * US-37 运营看板统计：所有指标 real COUNT from DB，不返回写死的演示数字。
 * deleted=1 的记录一律排除；无数据时各指标为 0（不是 1286/3421 那种假数）。
 */
@Service
public class AdminStatsService {
    @Autowired private BuddyDemandMapper buddyMapper;
    @Autowired private UserMapper userMapper;
    @Autowired private AuthMapper authMapper;

    public AdminStatsResponse getStats() {
        AdminStatsResponse stats = new AdminStatsResponse();
        stats.setDemandTotal(buddyMapper.selectCount(
                new LambdaQueryWrapper<BuddyDemand>().eq(BuddyDemand::getDeleted, 0)));
        stats.setOpenDemandTotal(buddyMapper.selectCount(
                new LambdaQueryWrapper<BuddyDemand>().eq(BuddyDemand::getDeleted, 0)
                        .eq(BuddyDemand::getStatus, "OPEN")));
        stats.setUserTotal(userMapper.selectCount(
                new LambdaQueryWrapper<User>().eq(User::getDeleted, 0)));
        // 两条认证路径任一成功即计入：CAS verified=1 或 旧学号认证 student_no 非空。
        stats.setVerifiedUserTotal(authMapper.selectCount(
                new LambdaQueryWrapper<Auth>()
                        .and(w -> w.eq(Auth::getVerified, true)
                                .or().isNotNull(Auth::getStudentNo))));
        return stats;
    }
}
