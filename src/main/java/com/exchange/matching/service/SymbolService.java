package com.exchange.matching.service;

import com.exchange.matching.cache.SymbolCatalog;
import com.exchange.matching.exception.MarketClosedException;
import com.exchange.matching.model.SymbolInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Referentiel des symboles cotes (module Marche).
 *
 * Toutes les lectures passent par SymbolCatalog, mis en cache: verifier qu'un
 * symbole est cote a chaque ordre ne coute plus de requete SQL.
 */
@Service
public class SymbolService {

    @Autowired
    private SymbolCatalog catalog;

    public List<SymbolInfo> list() {
        return catalog.all();
    }

    public List<String> codes() {
        return list().stream().map(SymbolInfo::symbol).toList();
    }

    /** @throws IllegalArgumentException si le symbole n'est pas cote */
    public SymbolInfo require(String symbol) {
        return list().stream()
            .filter(s -> s.symbol().equals(symbol))
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Symbole inconnu: " + symbol));
    }

    /** @throws MarketClosedException si la cotation du symbole est suspendue */
    public SymbolInfo requireTradable(String symbol) {
        SymbolInfo info = require(symbol);
        if (!info.isTradable()) {
            throw new MarketClosedException("La cotation de " + symbol + " est suspendue");
        }
        return info;
    }
}
