package com.exchange.matching.security;

import com.exchange.matching.cache.CacheNames;
import com.exchange.matching.persistence.entity.RevokedTokenEntity;
import com.exchange.matching.persistence.repository.RevokedTokenRepository;
import com.exchange.matching.persistence.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Donnees lues par TokenRevocationValidator a CHAQUE requete authentifiee.
 * Sans cache: 2 requetes SQL par appel d'API (jeton revoque ? etat du compte ?).
 * Avec cache: 0 requete tant que rien ne change.
 *
 * La securite impose que le cache ne soit JAMAIS en retard sur une decision:
 *   - deconnexion           -> @CachePut: le jeton est marque revoque dans le cache
 *   - suspension, role, mot de passe -> @CacheEvict: l'etat du compte est relu
 * Les annotations agissent APRES la validation de la transaction (cache
 * "transaction-aware", voir CacheConfig): on ne relit jamais l'ancien etat.
 *
 * En mode LOCAL (une seule instance) c'est exact. Avec plusieurs instances,
 * il faut le mode REDIS: sinon une suspension faite sur l'instance A resterait
 * ignoree par le cache local de l'instance B jusqu'a expiration du TTL.
 */
@Service
public class SecurityStateService {

    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RevokedTokenRepository revokedTokens;

    /** Etat de securite d'un compte; null (non mis en cache) si le compte n'existe pas. */
    @Cacheable(cacheNames = CacheNames.USER_SECURITY, key = "#username", unless = "#result == null")
    @Transactional(readOnly = true)
    public UserSecurityState stateOf(String username) {
        return userRepository.findByUsername(username).map(UserSecurityState::from).orElse(null);
    }

    /** Le jeton a-t-il ete revoque par une deconnexion ? */
    @Cacheable(cacheNames = CacheNames.REVOKED_TOKENS, key = "#jti")
    @Transactional(readOnly = true)
    public Boolean isRevoked(String jti) {
        return revokedTokens.existsById(jti);
    }

    /**
     * Revoque un jeton: ecriture en base ET mise a jour du cache (@CachePut ecrit
     * la valeur renvoyee, true, sous la cle du jeton).
     */
    @CachePut(cacheNames = CacheNames.REVOKED_TOKENS, key = "#jti")
    @Transactional
    public Boolean revoke(String jti, String username, Instant expiresAt) {
        if (!revokedTokens.existsById(jti)) {
            revokedTokens.save(new RevokedTokenEntity(jti, username, expiresAt));
        }
        return Boolean.TRUE;
    }

    /** L'etat du compte a change (statut, role, mot de passe): on oublie l'ancien etat et le profil. */
    @Caching(evict = {
        @CacheEvict(cacheNames = CacheNames.USER_SECURITY, key = "#username"),
        @CacheEvict(cacheNames = CacheNames.USER_PROFILES, key = "#username")
    })
    public void accountChanged(String username) {
        // le travail est fait par les annotations
    }
}
