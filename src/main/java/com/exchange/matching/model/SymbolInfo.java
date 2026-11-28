package com.exchange.matching.model;

import com.exchange.matching.persistence.entity.SymbolEntity;

import java.math.BigDecimal;

/**
 * Photo immuable d'un symbole cote, telle qu'elle est gardee en cache.
 * (On ne met jamais l'entite JPA SymbolEntity en cache: elle est modifiable
 * et attachee a une session Hibernate.)
 */
public record SymbolInfo(
    String symbol,
    String name,
    BigDecimal referencePrice,
    AccountStatus status
) {

    public static SymbolInfo from(SymbolEntity entity) {
        return new SymbolInfo(entity.getSymbol(), entity.getName(), entity.getReferencePrice(), entity.getStatus());
    }

    public boolean isTradable() {
        return status == AccountStatus.ACTIVE;
    }
}
