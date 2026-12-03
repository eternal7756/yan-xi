package com.yanxi.dto;

import lombok.Data;

import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;

/**
 * 修改/设置密码参数。
 * <p>
 * 首次设置密码时 oldPassword 可以为空（因为验证码注册的用户本来就没有密码）；
 * 再次修改时必须带上旧密码，防止会话被盗后直接篡改密码。
 *
 * @author 李石
 */
@Data
public class PasswordDTO {

    /**
     * 旧密码，首次设置时可为空
     */
    private String oldPassword;

    /**
     * 新密码
     */
    @NotBlank(message = "新密码不能为空")
    @Size(min = 6, max = 20, message = "密码长度需在 6~20 位之间")
    private String newPassword;
}
