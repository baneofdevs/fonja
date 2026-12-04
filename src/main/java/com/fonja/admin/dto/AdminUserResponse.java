package com.fonja.admin.dto;

import com.fonja.user.dto.UserResponse;

public record AdminUserResponse(UserResponse user, boolean admin) {}
