"use client";

import { MarketSummary, toNumber } from "@/lib/api";
import { formatPercent, formatPrice } from "@/lib/format";
import { setPref, usePref } from "@/lib/prefs";

/** Onglets des symboles; les favoris (etoile) passent en tete et sont gardes dans le navigateur. */
export function SymbolTabs({
  symbols,
  symbol,
  onSymbolChange,
}: {
  symbols: MarketSummary[];
  symbol: string;
  onSymbolChange: (symbol: string) => void;
}) {
  const watchlist = usePref("watchlist").split(",").filter(Boolean);
  const isFavorite = (s: string) => watchlist.includes(s);
  const sorted = [...symbols].sort((a, b) => Number(isFavorite(b.symbol)) - Number(isFavorite(a.symbol)));

  function toggle(s: string) {
    setPref("watchlist", (isFavorite(s) ? watchlist.filter((x) => x !== s) : [...watchlist, s]).join(","));
  }

  return (
    <nav aria-label="Symboles" className="flex overflow-x-auto border-b border-ink-700 bg-ink-900/60">
      {sorted.map((s) => {
        const last = toNumber(s.lastPrice ?? s.referencePrice);
        const change = ((last - toNumber(s.referencePrice)) / toNumber(s.referencePrice)) * 100;
        const active = s.symbol === symbol;
        const suspended = s.status === "SUSPENDED";
        const favorite = isFavorite(s.symbol);
        return (
          <div key={s.symbol} className="relative shrink-0 border-r border-ink-700">
            <button
              type="button"
              onClick={() => onSymbolChange(s.symbol)}
              aria-current={active ? "true" : undefined}
              title={s.name}
              className={`flex min-w-40 flex-col items-start gap-0.5 py-2.5 pl-4 pr-9 text-left transition-colors ${
                active ? "bg-ink-800 shadow-[inset_0_-2px_0_var(--gold-500)]" : "hover:bg-ink-800/60"
              }`}
            >
              <span className={`flex items-center gap-2 text-xs font-medium ${active ? "text-gold-400" : "text-paper-300"}`}>
                {s.symbol}
                {suspended && <span className="border border-ask-500/60 px-1 text-[10px] text-ask-400">Suspendu</span>}
              </span>
              <span className="flex items-baseline gap-2">
                <span className="num text-sm text-paper-100">{formatPrice(last)}</span>
                <span
                  className={`num text-xs ${change > 0 ? "text-bid-400" : change < 0 ? "text-ask-400" : "text-paper-500"}`}
                >
                  {formatPercent(change)}
                </span>
              </span>
            </button>
            <button
              type="button"
              onClick={() => toggle(s.symbol)}
              aria-pressed={favorite}
              aria-label={favorite ? `Retirer ${s.symbol} des favoris` : `Ajouter ${s.symbol} aux favoris`}
              title={favorite ? "Retirer des favoris" : "Ajouter aux favoris"}
              className={`absolute right-2 top-2 px-1 text-sm leading-none transition-colors ${
                favorite ? "text-gold-500" : "text-ink-500 hover:text-paper-300"
              }`}
            >
              {favorite ? "★" : "☆"}
            </button>
          </div>
        );
      })}
    </nav>
  );
}