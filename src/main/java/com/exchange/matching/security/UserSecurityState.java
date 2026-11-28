package com.exchange.matching.security;

import com.exchange.matching.model.AccountStatus;
import com.exchange.matching.model.Role;
import com.exchange.matching.persistence.entity.UserEntity;

/**
 * Ce qu'il faut savoir d'un compte pour accepter ou refuser un jeton:
 * son statut, son role et la version de ses jetons. Record immuable, garde
 * en cache (CacheNames.USER_SECURITY) car lu a chaque requete authentifiee.
 */
public record UserSecurityState(
    String username,
    AccountStatus status,
    Role role,
    int tokenVersion
) {

    public static UserSecurityState from(UserEntity user) {
        return new UserSecurityState(user.getUsername(), user.getStatus(), user.getRole(), user.getTokenVersion());
    }

    public boolean isActive() {
        return status == AccountStatus.ACTIVE;
    }
}
