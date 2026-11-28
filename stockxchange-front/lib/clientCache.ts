/**
 * Cache cote navigateur pour les donnees PUBLIQUES du marche.
 *
 * - Chaque reponse est gardee en memoire pendant une duree courte (TTL), alignee
 *   sur le Cache-Control renvoye par le serveur.
 * - Les appels simultanes a la meme ressource sont fusionnes (une seule requete
 *   reseau, partagee par tous les composants qui l'ont demandee).
 * - Le cache est vide des qu'un evenement de marche arrive par WebSocket, ou
 *   apres une action de l'utilisateur (ordre, annulation, action d'admin).
 *
 * Les donnees PRIVEES (wallet, ordres, historique, profil) ne passent jamais
 * par ce cache.
 *
 * Il s'ajoute au cache HTTP du navigateur: quand une entree a expire, fetch
 * renvoie l'ETag recu et le serveur repond 304 si rien n'a change.
 */

interface Entry {
  value?: unknown;
  expiresAt: number;
  inFlight?: Promise<unknown>;
}

const store = new Map<string, Entry>();
const counters = { hits: 0, misses: 0, shared: 0 };

export async function cached<T>(key: string, ttlMs: number, load: () => Promise<T>): Promise<T> {
  const now = Date.now();
  const entry = store.get(key);
  if (entry && "value" in entry && entry.expiresAt > now) {
    counters.hits++;
    return entry.value as T;
  }
  if (entry?.inFlight) {
    counters.shared++;
    return entry.inFlight as Promise<T>;
  }
  counters.misses++;
  const inFlight = load().then(
    (value) => {
      store.set(key, { value, expiresAt: Date.now() + ttlMs });
      return value;
    },
    (error) => {
      store.delete(key); // une erreur n'est jamais mise en cache
      throw error;
    },
  );
  store.set(key, { ...entry, expiresAt: entry?.expiresAt ?? 0, inFlight });
  return inFlight;
}

/** Oublie les entrees dont la cle commence par {@code prefix} (toutes si vide). */
export function invalidate(prefix = ""): void {
  for (const key of Array.from(store.keys())) {
    if (key.startsWith(prefix)) store.delete(key);
  }
}

export function clientCacheStats() {
  return { ...counters, entries: store.size };
}
