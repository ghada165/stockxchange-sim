"use client";

import { useSyncExternalStore } from "react";

export type Theme = "dark" | "light";

const STORAGE_KEY = "stockxchange.theme";
const listeners = new Set<() => void>();

// Au chargement du code dans le navigateur (avant l'hydratation de React),
// on reapplique le theme choisi lors d'une visite precedente.
if (typeof document !== "undefined") {
  try {
    if (window.localStorage.getItem(STORAGE_KEY) === "light") {
      document.documentElement.dataset.theme = "light";
    }
  } catch {
    // stockage indisponible: on reste en mode sombre
  }
}

/** Theme applique: lu sur <html data-theme>. */
function getTheme(): Theme {
  return document.documentElement.dataset.theme === "light" ? "light" : "dark";
}

export function setTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme;
  try {
    window.localStorage.setItem(STORAGE_KEY, theme);
  } catch {
    // stockage indisponible (navigation privee): le choix vaut pour la page en cours
  }
  listeners.forEach((listener) => listener());
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

/** Theme courant (sombre par defaut), partage par toutes les pages. */
export function useTheme(): Theme {
  return useSyncExternalStore(subscribe, getTheme, () => "dark");
}
