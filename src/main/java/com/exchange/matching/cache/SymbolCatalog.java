package com.exchange.matching.cache;

import com.exchange.matching.model.SymbolInfo;
import com.exchange.matching.persistence.repository.SymbolRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Referentiel des symboles, garde en cache.
 *
 * Il est lu a chaque ordre passe (le symbole est-il cote ? suspendu ?), a
 * chaque resume de marche et par le teneur de marche: sans cache, chacune de
 * ces lectures est une requete SQL pour une donnee qui ne change presque jamais.
 *
 * C'est un bean separe de SymbolService a dessein: une annotation @Cacheable
 * n'est appliquee que lors d'un appel qui passe par le proxy Spring, donc
 * depuis un AUTRE bean. Un appel interne (this.methode()) ne serait pas mis en cache.
 */
@Component
public class SymbolCatalog {

    @Autowired
    private SymbolRepository repository;

    /** Tous les symboles, dans l'ordre de cotation. Une seule entree de cache: la liste complete. */
    @Cacheable(cacheNames = CacheNames.SYMBOLS, key = "'all'")
    @Transactional(readOnly = true)
    public List<SymbolInfo> all() {
        return repository.findAllByOrderByCreatedAtAscSymbolAsc().stream()
            .map(SymbolInfo::from)
            .toList();
    }

    /**
     * Vide le referentiel (et les resumes de marche qui en dependent) apres une
     * modification par l'administrateur. Appele APRES la validation de la
     * transaction: la lecture suivante recharge la nouvelle version.
     */
    @Caching(evict = {
        @CacheEvict(cacheNames = CacheNames.SYMBOLS, allEntries = true),
        @CacheEvict(cacheNames = CacheNames.MARKET_SUMMARIES, allEntries = true)
    })
    public void evictAll() {
        // le travail est fait par les annotations
    }
}
