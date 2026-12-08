"use client";

import { OrderBookLevel, OrderBookResponse, toNumber } from "@/lib/api";
import { formatPercent, formatPrice, formatQty } from "@/lib/format";

const DEPTH = 10;

/** Niveaux d'un cote, du meilleur prix vers l'exterieur, avec la quantite cumulee. */
function withCumulative(levels: OrderBookLevel[]) {
  let sum = 0;
  return levels.slice(0, DEPTH).map((level) => {
    sum += toNumber(level.totalQuantity);
    return { level, cumulative: sum };
  });
}

function Levels({
  rows,
  side,
  maxCumulative,
  onPickPrice,
}: {
  rows: { level: OrderBookLevel; cumulative: number }[];
  side: "bid" | "ask";
  maxCumulative: number;
  onPickPrice: (price: number) => void;
}) {
  const color = side === "bid" ? "text-bid-400" : "text-ask-400";
  const barColor = side === "bid" ? "bg-bid-500/12" : "bg-ask-500/12";

  if (rows.length === 0) {
    return <p className="py-4 text-center text-xs text-paper-500">Aucun ordre</p>;
  }

  return (
    <ul>
      {rows.map(({ level, cumulative }) => (
        <li key={String(level.price)}>
          <button
            type="button"
            onClick={() => onPickPrice(toNumber(level.price))}
            title={`${level.orderCount} ordre(s). Cliquer pour reprendre ce prix`}
            className="relative grid w-full grid-cols-3 px-3 py-[3px] text-[13px] transition-colors hover:bg-ink-800"
          >
            {/* Barre de profondeur: proportionnelle a la quantite cumulee */}
            <span
              className={`absolute inset-y-0 right-0 ${barColor}`}
              style={{ width: `${Math.max((cumulative / maxCumulative) * 100, 2)}%` }}
              aria-hidden
            />
            <span className={`num relative text-left ${color}`}>{formatPrice(level.price)}</span>
            <span className="num relative text-right text-paper-100">{formatQty(level.totalQuantity)}</span>
            <span className="num relative text-right text-paper-500">{formatQty(cumulative)}</span>
          </button>
        </li>
      ))}
    </ul>
  );
}

export function OrderBookPanel({
  book,
  symbol,
  onPickPrice,
}: {
  book: OrderBookResponse | null;
  symbol: string;
  onPickPrice: (price: number) => void;
}) {
  const bids = withCumulative(book?.bids ?? []);
  const asksNearFirst = withCumulative(book?.asks ?? []);
  const asks = [...asksNearFirst].reverse(); // meilleure vente en bas, au contact du spread
  const maxCumulative = Math.max(bids.at(-1)?.cumulative ?? 0, asksNearFirst.at(-1)?.cumulative ?? 0, 1);

  const bestBid = bids[0] ? toNumber(bids[0].level.price) : NaN;
  const bestAsk = asksNearFirst[0] ? toNumber(asksNearFirst[0].level.price) : NaN;
  const spread = bestAsk - bestBid;

  return (
    <section className="panel">
      <header className="flex items-center justify-between border-b border-ink-700 px-3 py-2">
        <h2 className="panel-title">Carnet d&apos;ordres</h2>
        <span className="text-xs text-paper-500">{symbol}</span>
      </header>

      <div className="grid grid-cols-3 px-3 py-1.5 text-[11px] text-paper-500">
        <span>Prix</span>
        <span className="text-right">Quantité</span>
        <span className="text-right">Cumul</span>
      </div>

      {!book ? (
        <p className="py-6 text-center text-xs text-paper-500">Chargement…</p>
      ) : (
        <>
          <Levels rows={asks} side="ask" maxCumulative={maxCumulative} onPickPrice={onPickPrice} />
          <div className="num flex items-baseline justify-between border-y border-ink-700 bg-ink-800/60 px-3 py-1.5 text-xs">
            <span className="text-paper-500">Écart</span>
            <span className="text-paper-100">
              {formatPrice(spread)}
              <span className="ml-2 text-paper-500">{formatPercent((spread / bestAsk) * 100).replace("+", "")}</span>
            </span>
          </div>
          <Levels rows={bids} side="bid" maxCumulative={maxCumulative} onPickPrice={onPickPrice} />
        </>
      )}
    </section>
  );
}
