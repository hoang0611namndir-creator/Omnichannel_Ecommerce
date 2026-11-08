package com.omni.common.security;

/** 6 vai trò RBAC (khớp bảng roles của identity_db). Dùng với hasRole(...) / hasAnyRole(...). */
public final class Roles {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String CATALOG_STAFF = "CATALOG_STAFF";
    public static final String INVENTORY_STAFF = "INVENTORY_STAFF";
    public static final String ORDER_STAFF = "ORDER_STAFF";
    public static final String FINANCE_STAFF = "FINANCE_STAFF";
    public static final String ADMIN = "ADMIN";

    private Roles() {
    }
}
