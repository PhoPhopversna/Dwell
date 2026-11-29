package com.neo.dto;

import java.util.List;

/** Every permission (columns) and every role with its ticks (rows). */
public record PermissionMatrixResponse(
    List<PermissionResponse> permissions, List<RolePermissionsResponse> roles) {}
