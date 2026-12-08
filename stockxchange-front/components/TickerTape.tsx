"use client";

import { useEffect, useState } from "react";
import { MarketSummary, api, toNumber } from "@/lib/api";
import { formatPercent, formatPrice } from "@/lib/format";

/** Cours d'un symbole + sens du dernier mouvement depuis le rafraichissement precedent. */
export type LiveSymbol = MarketSummary & { tick: "up" | "down" | null };

/** Hook partage: cours de tous les symboles, rafraichis toutes les 5 s (null pendant le chargement). */
export function useLiveSymbols() {
  const [symbols, setSymbols] = useState<LiveSymbol[] | null>(null);
  useEffect(() => {
    const load = () =>
      api
        .symbols()
        .then((next) =>
          setSymbols((prev) =>
            next.map((s) => {
              const before = prev?.find((p) => p.symbol === s.symbol);
              const delta = before ? toNumber(s.lastPrice) - toNumber(before.lastPrice) : 0;
              return { ...s, tick: delta > 0 ? "up" : delta < 0 ? "down" : (before?.tick ?? null) };
            }),
          ),
        )
        .catch(() => setSymbols([]));
    load();
    const id = window.setInterval(load, 5_000);
    return () => window.clearInterval(id);
  }, []);
  return symbols;
}

/** Variation du dernier cours par rapport au prix de reference, en %. */
export function changeOf(s: MarketSummary) {
  const ref = toNumber(s.referencePrice);
  return ((toNumber(s.lastPrice ?? s.referencePrice) - ref) / ref) * 100;
}

/** Bandeau defilant des cours, sobre, facon fil d'agence financiere. */
export function TickerTape() {
  const symbols = useLiveSymbols();
  if (!symbols?.length) return <div className="h-8 border-b border-ink-700 bg-ink-900" aria-hidden />;

  const items = symbols.map((s) => {
    const change = changeOf(s);
    const tone = change > 0 ? "text-bid-400" : change < 0 ? "text-ask-400" : "text-paper-500";
    return (
      <span key={s.symbol} className="num flex shrink-0 items-baseline gap-2 border-r border-ink-700 px-6 text-xs">
        <span className="font-semibold text-paper-100">{s.symbol}</span>
        <span className="text-paper-300">{formatPrice(s.lastPrice ?? s.referencePrice)}</span>
        <span className={tone}>
          {change > 0 ? "▲" : change < 0 ? "▼" : ""} {formatPercent(change)}
        </span>
      </span>
    );
  });

  return (
    <div className="tape overflow-hidden border-b border-ink-700 bg-ink-900 py-2" role="marquee" aria-label="Cours en direct">
      {/* Liste repetee pour remplir les grands ecrans, puis doublee pour boucler sans couture */}
      <div className="tape-track">
        {[0, 1, 2, 3].map((n) => (
          <div key={n} className="flex" aria-hidden={n > 0}>
            {items}
          </div>
        ))}
      </div>
    </div>
  );
}