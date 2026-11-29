package com.neo.common.security;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** JWT rules on top of Spring's checks (docs/services/common-security.md#configuration). */
@ConfigurationProperties(prefix = "app.security.jwt")
public record DwellJwtProperties(
    List<String> allowedClients, String permissionClient, String principalClaim) {

  public DwellJwtProperties {
    allowedClients =
        allowedClients == null || allowedClients.isEmpty()
            ? List.of("dwell-client")
            : List.copyOf(allowedClients);
    if (permissionClient == null || permissionClient.isBlank()) {
      permissionClient = DwellPermissions.CLIENT;
    }
    if (principalClaim == null || principalClaim.isBlank()) {
      principalClaim = "preferred_username";
    }
  }
}
