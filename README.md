# StockXchange Sim — Moteur de matching d'ordres boursiers

Plateforme de bourse simulée avec moteur de matching temps réel
(priorité prix puis temps), API REST Spring Boot, persistance JPA et
diffusion WebSocket du carnet d'ordres, avec un front Next.js.

## Stack
- **Backend** : Java 21, Spring Boot 3.3 (Web, Data JPA, Validation, WebSocket STOMP)
- **Base** : PostgreSQL uniquement (application et tests) ; schéma géré par Flyway
- **Front** : Next.js 16, React 19, Tailwind CSS 4, STOMP sur SockJS
- **Tests** : JUnit 5, Mockito, MockMvc, AssertJ (225 tests : controllers, services, moteur, intégration) ; couverture JaCoCo ; intégration continue GitHub Actions
- **Documentation API** : Swagger UI / OpenAPI 3 (springdoc-openapi)
- **Cache** : Spring Cache + Caffeine (local), cache de second niveau Hibernate (JCache), Redis (distribué), ETag / Cache-Control (HTTP), cache du navigateur

## Lancer le projet

### Backend
```bash
docker compose up -d postgres
mvn spring-boot:run
```
Par défaut : PostgreSQL sur `localhost:5433` (conteneur du `docker-compose.yml`) (base, utilisateur et mot de passe `exchange`,
modifiables par `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`). Au premier démarrage, les
symboles, les heures de marché et les comptes de démonstration sont créés, et
un teneur de marché (`market-maker`) remplit le carnet de chaque symbole.

Tout dans Docker (backend et front compris, sans Java, Maven ni Node sur la machine) :
```bash
docker compose --profile app up -d --build
```
Deux images sont construites : le backend par le `Dockerfile` à la racine (compilation Maven, puis
exécution sur un JRE seul) et le front par `stockxchange-front/Dockerfile`. Ouvrir ensuite
http://localhost:3000 ; le backend répond sur http://localhost:8080.

### Front
```bash
cd stockxchange-front
npm install
npm run dev
```
Puis ouvrir http://localhost:3000.

### Comptes de démonstration
| Utilisateur | Mot de passe | Rôle |
|---|---|---|
| `alice`, `bob`, `carol` | `password123` | Trader |
| `admin` | `admin123` | Administrateur |

Sans connexion, on navigue en **visiteur** (consultation du marché seulement).

### Documentation de l'API (Swagger)
Backend lancé, ouvrir **http://localhost:8080/swagger-ui.html** (description JSON :
`/v3/api-docs`). Tous les endpoints y sont documentés et testables.

Pour un endpoint protégé : exécuter `POST /api/auth/login` (par exemple
`{"username":"admin","password":"admin123"}`), copier le `token` de la réponse,
cliquer sur **Authorize** et le coller.

### Tests
```bash
docker compose up -d postgres
mvn test
```
Les tests d'intégration utilisent le même PostgreSQL que l'application, dans un schéma à part
(`exchange_test`), vidé puis recréé par Flyway à chaque lancement : les données de l'application
(schéma `public`) ne sont pas touchées.

Couverture de code (JaCoCo) : `mvn test -Pcoverage`, puis ouvrir `target/site/jacoco/index.html`.

**Intégration continue** : à chaque push et pull request, `.github/workflows/ci.yml` lance tous les
tests du backend sur GitHub Actions avec un PostgreSQL et un Redis réels (tests Redis compris, ignorés par
défaut en local) et publie le rapport de couverture ; un second job vérifie le front (lint, tests Vitest, build).

225 tests, dont des tests unitaires pour **tous les controllers et tous les services** :

| Classe testée | Fichier de test | Technique |
|---|---|---|
| 7 controllers (`Auth`, `Order`, `Market`, `Wallet`, `History`, `Admin`, `SymbolAdmin`) | `controller/*ControllerTest` | `@WebMvcTest` + `MockMvc`, services en `@MockBean` : statut HTTP, corps JSON, validation, erreurs 400/401/403/404/409/422 |
| 10 services (`Trading`, `StopOrder`, `SymbolAdmin`, `Auth`, `Admin`, `Reporting`, `MarketHours`, `Symbol`, `Token`, `ActivityLog`) | `service/*ServiceTest` | JUnit 5 + Mockito (`@Mock`, `ArgumentCaptor`, `InOrder`) ; `TradingServiceTest` utilise le vrai moteur et vérifie les soldes après règlement |
| Moteur, heures de marché, chandeliers | `engine/`, `model/`, `reporting/` | Tests unitaires et de concurrence |
| Application complète | `ApiIntegrationTest` | Workflows du cahier des charges par HTTP, dont le CRUD complet d'un symbole et les ordres stop (déclenchement, rejet) |

Le CRUD de référence pour le TP 5 est `SymbolAdminController` / `SymbolAdminService`.

## Couverture du cahier des charges

| Module | Fonctionnalités | Où |
|---|---|---|
| Auth & Utilisateurs | Inscription / connexion **JWT**, déconnexion (révocation), changement de mot de passe, verrouillage après 5 échecs, profil, attribution de rôle Trader / Admin | `AuthController`, `AuthService`, `TokenService`, `SecurityConfig`, package `security/` |
| Marché | Symboles en base, prix courant, **historique de prix** (chandeliers 1m/5m/15m/1h), **heures d'ouverture** | `MarketController`, `SymbolService`, `MarketHoursService`, `ReportingService` |
| Ordres | LIMIT / MARKET / STOP (déclenché par le dernier cours, puis exécuté au marché), annulation, ordres en cours et historique | `OrderController`, `TradingService`, `StopOrderService` |
| Matching Engine | Priorité prix puis temps, exécution totale ou partielle, un carnet par symbole | `engine/` |
| Wallet & Positions | Solde disponible / bloqué, blocage des fonds (BUY) et des actions (SELL), règlement | `TradingService`, `WalletController` |
| Notification temps réel | Carnet et trades en direct (WebSocket STOMP) | `event/MarketBroadcaster` |
| Historique & Reporting | Historique par utilisateur (relevé + export CSV), par symbole, **statistiques** (volume, VWAP, plus haut/bas) | `HistoryController`, `ReportingService` |
| Administration | **CRUD des symboles** (ajouter, consulter, modifier, suspendre, supprimer), superviser / suspendre les utilisateurs, **journal d'activité global**, heures de marché | `SymbolAdminController`, `SymbolAdminService`, `AdminController`, `AdminService`, `ActivityLogService` |

| Acteur | Droits (vérifiés par `SecurityConfig`) |
|---|---|
| Visiteur | `GET /api/market/**`, inscription, connexion |
| Trader | + `/api/orders/**`, `/api/wallet/**`, `/api/history/**` |
| Admin | `/api/admin/**` (ne passe pas d'ordres) |
| Système | Le moteur apparie, règle et diffuse automatiquement dans `TradingService` |

## Injection de dépendances
Tous les beans Spring (services, contrôleurs, configuration, sécurité) reçoivent leurs
dépendances par **`@Autowired` sur les champs**, comme dans le cours. Les records (DTO),
les entités JPA et les classes du domaine (`Order`, `MatchingEngine`…) ne sont pas des
beans et gardent leurs constructeurs.

Dans les tests unitaires, `@InjectMocks` (Mockito) remplit ces champs ; pour un
service construit à la main, `TestInjection.inject(new MonService(), dep1, dep2…)`
fait la même chose que Spring.

## Authentification et règles d'accès
Architecture du cours *Authentification dans Spring Boot avec Spring Security* :

| Brique | Classe |
|---|---|
| `SecurityFilterChain` (règles d'accès) | `config/SecurityConfig` |
| `AuthenticationManager` (vérifie login + mot de passe) | `config/SecurityConfig` → `DaoAuthenticationProvider` |
| `UserDetailsService` (charge l'utilisateur depuis la base) | `security/CustomUserDetailsService` |
| `PasswordEncoder` (hachage) | `BCryptPasswordEncoder` |
| Émission du JWT (jti, sub, roles, ver, exp) | `service/TokenService` |
| Validation de chaque jeton (révocation, suspension, version) | `security/TokenRevocationValidator` |
| Réponses 401 / 403 en JSON | `security/JsonSecurityErrorHandler` |

- **Sans état** : aucune session serveur, le jeton est renvoyé dans `Authorization: Bearer <jeton>`.
- **Mots de passe** : hachés en BCrypt ; au moins 8 caractères, une lettre et un chiffre.
- **Déconnexion** : l'identifiant du jeton (`jti`) est mis en liste de révocation jusqu'à son expiration.
- **Invalidation globale** : changer de mot de passe ou de rôle, ou être suspendu, incrémente la
  version des jetons du compte (`ver`) : tous les jetons déjà émis sont refusés.
- **Verrouillage** : 5 échecs consécutifs verrouillent le compte 15 minutes (configurable).
- **Messages neutres** : un utilisateur inconnu et un mauvais mot de passe donnent la même erreur.
- **Règles d'accès en double** : par URL (`SecurityConfig`) et par méthode (`@PreAuthorize`) ;
  toute route non déclarée est refusée (`denyAll`).
- Il reste toujours au moins un administrateur actif ; un admin ne peut modifier ni son rôle ni son statut.

## Cache des données
Toutes les lectures fréquentes passent par l'abstraction **Spring Cache** (`@Cacheable`, `@CachePut`,
`@CacheEvict`) ; le moteur de cache se choisit par configuration, sans changer le code métier.

| Niveau | Mécanisme | Où |
|---|---|---|
| Application, **local** (monolithe / full-stack) | Caffeine en mémoire : TTL + taille max par cache, statistiques | `config/CacheConfig` (`exchange.cache.mode=local`, défaut) |
| Entités JPA, **local** | Cache de second niveau Hibernate (JCache + Caffeine) sur `SymbolEntity`, `MarketSettingsEntity` | `@Cache(READ_WRITE)`, `application.conf` |
| Application, **distribué** (microservices / plusieurs instances) | Redis : valeurs en JSON typé, TTL par cache, préfixe de clés | profil `redis` (`application-redis.yml`) |
| HTTP | `ETag` (réponse 304 si rien n'a changé) + `Cache-Control` par route ; `no-store` sur les données privées | `config/HttpCacheConfig`, `MarketController` |
| Navigateur | Cache mémoire avec TTL et requêtes partagées, vidé par les événements WebSocket | `stockxchange-front/lib/clientCache.ts` |

| Cache | Contenu | TTL | Vidé quand |
|---|---|---|---|
| `symbols` | catalogue des symboles (`SymbolInfo`) | 10 min | création, modification, suspension, suppression d'un symbole |
| `marketSummaries` | résumé du marché | 30 s | chaque ordre / annulation / trade |
| `symbolStats`, `candles` | statistiques et chandeliers d'un symbole | 30 s / 1 min | trade sur ce symbole |
| `userSecurity` | statut, rôle, version des jetons | 5 min | suspension, rôle, déverrouillage, mot de passe |
| `revokedTokens` | jetons révoqués (`jti`) | 1 h | écrit à la déconnexion (`@CachePut`) |
| `userProfiles` | profil de l'utilisateur | 10 min | mis à jour par `@CachePut` |

- **Cohérence** : le cache est vidé à chaque écriture ; le TTL n'est qu'un filet de sécurité.
  Les mises à jour du cache sont appliquées **après le commit** (`TransactionAwareCacheManagerProxy`).
- **Sécurité** : une suspension ou un changement de mot de passe vide `userSecurity` : le jeton est refusé
  dès la requête suivante. Avec plusieurs instances, il faut le mode Redis (un cache local ne verrait pas
  la suspension faite sur une autre instance).
- **Panne de Redis** : l'erreur est journalisée et la lecture se fait en base (`LoggingCacheErrorHandler`).
- **Supervision** : `GET /api/admin/caches` (taille, hits, misses, taux de réussite, cache Hibernate) et
  `DELETE /api/admin/caches` ; section « Caches » de la page Admin.

### Mode distribué (Redis)
```bash
docker compose up -d postgres redis
mvn spring-boot:run -Dspring-boot.run.profiles=redis
```
Deux instances qui partagent la base PostgreSQL et le cache :
```bash
mvn -DskipTests package
java -jar target/matching-engine-0.1.0-SNAPSHOT.jar --spring.profiles.active=redis --server.port=8080
java -jar target/matching-engine-0.1.0-SNAPSHOT.jar --spring.profiles.active=redis --server.port=8081 --exchange.seed-market=false
```
Une suspension faite sur le port 8080 est visible immédiatement sur le port 8081.
Tests Redis : `mvn test -Dredis.tests=true` (Redis lancé).

## Fonctionnalités du moteur
- **Ordre MARKET protégé** : prix plafonné au pire niveau du carnet au moment
  de l'envoi, pour qu'un acheteur ne dépense jamais plus que ce qui a été bloqué
- **Anti-auto-trade** : un utilisateur ne peut pas exécuter contre son propre ordre
- **Réservation** des fonds ou des actions avant le matching, libération exacte à l'annulation
- Rechargement du carnet au redémarrage (base PostgreSQL persistante)

## API REST

| Méthode | URL | Accès | Rôle |
|---|---|---|---|
| POST | `/api/auth/register` | public | Inscription d'un trader, renvoie un jeton |
| POST | `/api/auth/login` | public | Connexion, renvoie un jeton |
| POST | `/api/auth/logout` | connecté | Déconnexion : révoque le jeton |
| GET / PUT | `/api/auth/me` | connecté | Profil |
| PUT | `/api/auth/password` | connecté | Changer de mot de passe (invalide les autres jetons) |
| GET | `/api/market/status` | public | Marché ouvert ou fermé, horaires |
| GET | `/api/market/symbols` | public | Symboles, statut, dernier prix, meilleurs prix |
| GET | `/api/market/{symbol}/orderbook` | public | Carnet d'ordres |
| GET | `/api/market/{symbol}/trades` | public | 50 dernières transactions |
| GET | `/api/market/{symbol}/candles?interval=1m` | public | Historique de prix |
| GET | `/api/market/{symbol}/stats` | public | Statistiques 24 h |
| POST | `/api/orders` | trader | Passer un ordre |
| DELETE | `/api/orders/{id}` | trader | Annuler un ordre actif |
| GET | `/api/orders/my` | trader | Mes ordres |
| GET | `/api/wallet` | trader | Solde et positions |
| GET | `/api/history/trades` | trader | Relevé de mes exécutions |
| GET | `/api/admin/overview` | admin | Tableau de bord |
| GET | `/api/admin/users` | admin | Utilisateurs |
| PATCH | `/api/admin/users/{username}/status` | admin | Suspendre / réactiver |
| PATCH | `/api/admin/users/{username}/role` | admin | Attribuer le rôle TRADER ou ADMIN |
| POST | `/api/admin/users/{username}/unlock` | admin | Lever un verrouillage après échecs |
| POST | `/api/admin/symbols` | admin | Ajouter un symbole (201) |
| GET | `/api/admin/symbols` | admin | Lister les symboles |
| GET | `/api/admin/symbols/{symbol}` | admin | Détail d'un symbole (404 si inconnu) |
| PUT | `/api/admin/symbols/{symbol}` | admin | Modifier le nom et le prix de référence |
| PATCH | `/api/admin/symbols/{symbol}/status` | admin | Suspendre / réactiver un symbole |
| DELETE | `/api/admin/symbols/{symbol}` | admin | Supprimer un symbole (204 ; 409 si des traders ont déjà passé des ordres dessus) |
| PUT | `/api/admin/market-hours` | admin | Heures d'ouverture |
| GET | `/api/admin/logs?actor=&action=` | admin | Journal d'activité |

Authentification : en-tête `Authorization: Bearer <jeton>` (jeton renvoyé par login ou register).
WebSocket (STOMP sur `/ws`, public) : `/topic/market/{symbol}/orderbook` et `/topic/market/{symbol}/trades`.

## Notions Java 21 utilisées
| Notion | Où |
|---|---|
| **Records** | Tous les DTO (`dto/`), `Trade`, `MatchResult`, `MarketHours` (record avec comportement), `TradeStats` (projection JPQL `select new`), `ExchangeProperties` et ses records imbriqués, événements `MarketEvent` |
| **Record patterns** | `MarketBroadcaster.publish` (switch qui déconstruit les événements), `TradingService.validateRequest` (switch avec gardes `when`) |
| **Sealed interface** | `MarketEvent permits OrderBookUpdated, TradeExecuted` : switch exhaustif sans `default` |
| **Virtual threads** | `spring.threads.virtual.enabled: true` (une requête = un virtual thread) ; test de concurrence avec `newVirtualThreadPerTaskExecutor()` ; verrous `ReentrantLock` plutôt que `synchronized` |

## Structure
```
src/main/java/com/exchange/matching/
├── model/        Order, Trade (record), enums — domaine pur, sans framework
├── engine/       OrderBook, MatchingEngine, MatchResult — cœur algorithmique
├── service/      TradingService (réservation, règlement), StopOrderService (ordres stop), AuthService, TokenService,
│                 SymbolService, SymbolAdminService, MarketHoursService, ReportingService, AdminService, ActivityLogService
├── reporting/    CandleAggregator, TradeStats — calculs de reporting purs
├── controller/   Auth, Order, Market, Wallet, History, Admin, SymbolAdmin + GlobalExceptionHandler
├── dto/          Records d'entrée/sortie de l'API
├── event/        MarketEvent (sealed), MarketBroadcaster (WebSocket)
├── persistence/  Entités JPA + repositories
├── cache/        Noms et propriétés des caches, SymbolCatalog, MarketDataCache
├── config/       Cache (CacheConfig, HttpCacheConfig), sécurité JWT + CORS, Swagger (OpenApiConfig), WebSocket, données initiales, chargement du carnet, teneur de marché, propriétés
└── exception/    Exceptions métier
stockxchange-front/   Interface Next.js
```

## Choix techniques et limites
- **Concurrence** : un `ReentrantLock` par symbole dans le moteur ; deux
  symboles différents se traitent en parallèle.
- **Pas d'interblocage en base** : le règlement d'un trade verrouille tous
  les comptes concernés dans un ordre global fixe (wallets triés par
  utilisateur, puis positions, puis ordres).
- **Limite assumée** : le matching se fait en mémoire, hors transaction. Si
  le règlement en base échouait après un match, mémoire et base
  divergeraient. En production, on utiliserait un journal d'événements
  (event sourcing / outbox pattern).
- **Ordres stop** : un stop passe à `TRIGGERED` dans la même transaction que l'enregistrement de son
  ordre au marché. Si l'application s'arrête entre les deux, rien n'est commité : le stop reste en
  attente et repart au prochain cours.
- **Authentification** : JWT signé en HMAC-SHA256 (signé, pas chiffré : il ne contient aucun secret).
  Changer `exchange.security.jwt-secret` et le mot de passe admin en production
  (variables `EXCHANGE_SECURITY_JWT_SECRET` et `EXCHANGE_SECURITY_ADMIN_PASSWORD`).
- Prix au centime et quantités en actions entières : aucun arrondi sur les
  montants bloqués.
