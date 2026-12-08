"use client";

import { useEffect, useState } from "react";
import { MarketSummary, toNumber } from "@/lib/api";
import { formatPrice } from "@/lib/format";
import { readPref, setPref, usePref } from "@/lib/prefs";

interface Alert {
  id: string;
  symbol: string;
  price: number;
  /** Sens attendu, fixe a la creation selon le cours du moment. */
  direction: "above" | "below";
}

function parse(raw: string): Alert[] {
  try {
    const value = JSON.parse(raw);
    return Array.isArray(value) ? value : [];
  } catch {
    return [];
  }
}

const save = (alerts: Alert[]) => setPref("alerts", JSON.stringify(alerts));

/** Vrai si le cours a atteint le seuil de l'alerte. */
export function isTriggered(alert: Alert, last: number) {
  return alert.direction === "above" ? last >= alert.price : last <= alert.price;
}

/**
 * Alertes de prix gardees dans le navigateur: quand un cours franchit le seuil,
 * l'alerte se declenche une fois (message + notification systeme si autorisee) puis disparait.
 */
export function PriceAlerts({
  symbol,
  symbols,
  onTrigger,
}: {
  symbol: string;
  symbols: MarketSummary[];
  onTrigger: (message: string) => void;
}) {
  const alerts = parse(usePref("alerts"));
  const [price, setPrice] = useState("");
  const lastOf = (s: string) => {
    const summary = symbols.find((x) => x.symbol === s);
    return toNumber(summary?.lastPrice ?? summary?.referencePrice);
  };

  // A chaque nouveau cours: declenche puis retire les alertes atteintes.
  // Verrou partage entre onglets: l'alerte n'est declenchee que par le premier qui la voit.
  useEffect(() => {
    const check = () => {
      const current = parse(readPref("alerts"));
      const hit = current.filter((a) => {
        const summary = symbols.find((x) => x.symbol === a.symbol);
        const last = toNumber(summary?.lastPrice ?? summary?.referencePrice);
        return Number.isFinite(last) && isTriggered(a, last);
      });
      if (hit.length === 0) return;
      save(current.filter((a) => !hit.includes(a)));
      for (const a of hit) {
        const message = `${a.symbol} a ${a.direction === "above" ? "atteint" : "touché"} ${formatPrice(a.price)} $`;
        onTrigger(message);
        if ("Notification" in window && Notification.permission === "granted") {
          new Notification("Alerte de prix", { body: message });
        }
      }
    };
    if (navigator.locks) void navigator.locks.request("stockxchange-alerts", check);
    else check();
  }, [symbols, onTrigger]);

  function add(e: React.FormEvent) {
    e.preventDefault();
    const target = Number(price);
    const last = lastOf(symbol);
    if (!(target > 0) || !Number.isFinite(last)) return;
    save([
      ...alerts,
      { id: crypto.randomUUID(), symbol, price: target, direction: target >= last ? "above" : "below" },
    ]);
    setPrice("");
    if ("Notification" in window && Notification.permission === "default") void Notification.requestPermission();
  }

  return (
    <section className="panel">
      <header className="flex items-center justify-between border-b border-ink-700 px-3 py-2">
        <h2 className="panel-title">Alertes de prix</h2>
        <span className="text-xs text-paper-500">{alerts.length} active(s)</span>
      </header>
      <form onSubmit={add} className="flex gap-2 p-3">
        <label className="sr-only" htmlFor="alert-price">
          Seuil d&apos;alerte pour {symbol}
        </label>
        <input
          id="alert-price"
          type="number"
          inputMode="decimal"
          step="0.01"
          min="0.01"
          required
          value={price}
          onChange={(e) => setPrice(e.target.value)}
          placeholder={`${symbol} à ${formatPrice(lastOf(symbol))}`}
          className="field num min-w-0 flex-1 py-1 text-xs"
        />
        <button type="submit" className="btn">
          Créer
        </button>
      </form>
      {alerts.length > 0 && (
        <ul className="border-t border-ink-700 text-xs">
          {alerts.map((a) => (
            <li key={a.id} className="flex items-center justify-between px-3 py-1.5">
              <span className="text-paper-300">
                {a.symbol} {a.direction === "above" ? "≥" : "≤"} <span className="num text-paper-100">{formatPrice(a.price)}</span>
              </span>
              <button
                type="button"
                onClick={() => save(alerts.filter((x) => x.id !== a.id))}
                className="text-paper-500 transition-colors hover:text-ask-400"
                aria-label={`Supprimer l'alerte ${a.symbol} à ${formatPrice(a.price)}`}
              >
                Supprimer
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
