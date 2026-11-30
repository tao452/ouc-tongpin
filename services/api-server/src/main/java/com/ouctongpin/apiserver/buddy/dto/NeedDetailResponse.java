package com.ouctongpin.apiserver.buddy.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.util.List;

/**
 * 单条搭子需求详情（US-12）。字段口径与广场列表项保持一致，
 * 额外带发布人展示信息，供详情页「申请成为搭子」直接使用。
 */
@Data
public class NeedDetailResponse {
    private String id;
    private String title;
    private String description;
    private String category;
    private String scene;
    private String time;
    private String location;
    /** 单位 km；调用方未传坐标时为 null。 */
    private Double distance;
    private List<String> tags;
    /** 表内无参与人数字段，当前只有发布人。 */
    private Integer peopleCount = 1;
    private String publishTime;
    private String publishText;
    private String status;

    /** 发布人展示卡；userId 供申请接口定位接收人，不暴露学号等认证信息。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Publisher publisher;

    @Data
    public static class Publisher {
        private String userId;
        private String nickname;
        private String avatar;
    }
}
