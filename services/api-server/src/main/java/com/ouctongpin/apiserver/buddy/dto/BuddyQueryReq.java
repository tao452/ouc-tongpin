package com.ouctongpin.apiserver.buddy.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import java.math.BigDecimal;

/** US-11 找搭子广场查询条件：活动类型 + 时间 + 距离 + 游标分页。 */
@Data
public class BuddyQueryReq {
    @jakarta.validation.constraints.Size(max=100)
    private String keyword;
    @jakarta.validation.constraints.Size(max=64)
    private String scene;
    @Min(value = 0, message = "cursorId 不能为负数")
    private Long cursorId = 0L;
    private BigDecimal myLongitude;
    private BigDecimal myLatitude;
    @Min(value = 1, message = "radius 必须大于 0")
    @Max(value = 50000, message = "radius 不能超过 50000 米")
    private Integer radius = 5000;
    @Min(value = 1, message = "size 必须大于 0")
    @Max(value = 50, message = "size 不能超过 50")
    private Integer size = 10;

    /** 活动时间下界（ISO-8601 date 或 date-time），闭区间；与 timeWindow 二选一，明确边界优先。 */
    private String timeFrom;
    /** 活动时间上界（ISO-8601 date 或 date-time），闭区间。 */
    private String timeTo;
    /** 语义时间窗：TODAY / TOMORROW / THIS_WEEK / WEEKEND / ALL，后端换算成 event_time 区间。 */
    private String timeWindow;
}
