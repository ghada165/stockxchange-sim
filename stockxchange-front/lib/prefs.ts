"use client";

import { useSyncExternalStore } from "react";

/** Preferences d'affichage gardees dans le navigateur (page Parametres). */
export const PREF_DEFAULTS = {
  chartInterval: "1m",
  chartType: "candles",
  chartMa: "on",
  watchlist: "", // symboles favoris, separes par des virgules
  alerts: "[]", // alertes de prix (JSON)
  confirmOrders: "on", // recapitulatif a confirmer avant chaque envoi d'ordre
} as const;

export type PrefKey = keyof typeof PREF_DEFAULTS;

const PREFIX = "stockxchange.pref.";
const listeners = new Set<() => void>();

export function readPref(key: PrefKey): string {
  try {
    return window.localStorage.getItem(PREFIX + key) ?? PREF_DEFAULTS[key];
  } catch {
    return PREF_DEFAULTS[key];
  }
}

export function setPref(key: PrefKey, value: string) {
  try {
    window.localStorage.setItem(PREFIX + key, value);
  } catch {
    // stockage indisponible: le choix vaut pour la page en cours seulement
  }
  listeners.forEach((l) => l());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  // Un autre onglet a change une preference (ex. alerte deja declenchee et retiree la-bas)
  const onStorage = (e: StorageEvent) => {
    if (e.key === null || e.key.startsWith(PREFIX)) listener();
  };
  window.addEventListener("storage", onStorage);
  return () => {
    listeners.delete(listener);
    window.removeEventListener("storage", onStorage);
  };
}

/** Valeur courante d'une preference; la valeur par defaut pendant le rendu serveur. */
export function usePref(key: PrefKey): string {
  return useSyncExternalStore(subscribe, () => readPref(key), () => PREF_DEFAULTS[key]);
}
