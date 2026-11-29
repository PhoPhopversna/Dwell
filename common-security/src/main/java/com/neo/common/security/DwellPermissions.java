package com.neo.common.security;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The permissions services check; identity creates missing ones in Keycloak at startup. */
public final class DwellPermissions {

  /** The Keycloak client whose roles are the permissions. */
  public static final String CLIENT = "dwell-api";

  /** Bundles every permission so new ones reach tokens; never assign it to users. */
  public static final String SCOPE_ROLE = "permission-scope";

  public static final String CATEGORY_READ = "category:read";
  public static final String CATEGORY_WRITE = "category:write";
  public static final String PRODUCT_READ = "product:read";
  public static final String PRODUCT_WRITE = "product:write";
  public static final String ROLE_READ = "role:read";
  public static final String ROLE_WRITE = "role:write";
  public static final String USER_ROLE_ASSIGN = "user-role:assign";
  public static final String USER_MANAGE = "user:manage";
  public static final String ROUTE_MANAGE = "route:manage";

  /** Every permission with the description shown in the matrix (used when creating it). */
  public static final Map<String, String> DESCRIPTIONS = descriptions();

  public static final List<String> ALL = List.copyOf(DESCRIPTIONS.keySet());

  private static Map<String, String> descriptions() {
    Map<String, String> d = new LinkedHashMap<>();
    d.put(CATEGORY_READ, "Read categories and their attributes");
    d.put(CATEGORY_WRITE, "Create, change and delete categories and their attributes");
    d.put(PRODUCT_READ, "Read products, variants and images");
    d.put(PRODUCT_WRITE, "Create, change and delete products, variants and images");
    d.put(ROLE_READ, "List roles, their permissions and a user's roles");
    d.put(ROLE_WRITE, "Create and delete roles and tick their permissions");
    d.put(USER_ROLE_ASSIGN, "Give users roles and take them away");
    d.put(USER_MANAGE, "Activate and deactivate users");
    d.put(ROUTE_MANAGE, "Manage the gateway's routes");
    return java.util.Collections.unmodifiableMap(d);
  }

  private DwellPermissions() {}
}
