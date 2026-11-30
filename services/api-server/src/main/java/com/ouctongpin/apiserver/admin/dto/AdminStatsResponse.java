package com.ouctongpin.apiserver.admin.dto;

import lombok.Data;
import java.time.Instant;

/** 运营看板真实统计；与契约 AdminStats schema 一一对应。 */
@Data
public class AdminStatsResponse {
    private long demandTotal;
    private long openDemandTotal;
    private long userTotal;
    private long verifiedUserTotal;
    private long teamTotal;
    private Instant computedAt = Instant.now();
}
