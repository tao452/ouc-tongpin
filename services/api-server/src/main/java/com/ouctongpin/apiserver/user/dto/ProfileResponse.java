package com.ouctongpin.apiserver.user.dto;

import lombok.Data;

import java.util.List;

/** Response of PUT /api/user/profile: echoes the normalised stored profile. */
@Data
public class ProfileResponse {
    private String nickname;
    private String avatarUrl;
    private String bio;
    private List<String> interestTags;
    private List<String> skillTags;
    /** 四栏画像：我的雷点（契合度减分用）。 */
    private List<String> tabooTags;
    /** 四栏画像：我想找（搭子类型，契合度加分用）。 */
    private List<String> wantTags;
}
