"use client";

import { MarketSummary, OrderBookResponse, SymbolStats, TradeResponse, toNumber } from "@/lib/api";
import { formatMoney, formatPercent, formatPrice, formatQty } from "@/lib/format";

export function MarketHeader({
  symbol,
  summary,
  book,
  trades,
  stats,
}: {
  symbol: string;
  summary: MarketSummary | undefined;
  book: OrderBookResponse | null;
  trades: TradeResponse[];
  stats: SymbolStats | null;
}) {
  const reference = toNumber(summary?.referencePrice);
  const last = trades[0] ? toNumber(trades[0].price) : toNumber(summary?.lastPrice ?? summary?.referencePrice);
  const change = ((last - reference) / reference) * 100;
  const bestBid = book?.bids[0] ? toNumber(book.bids[0].price) : NaN;
  const bestAsk = book?.asks[0] ? toNumber(book.asks[0].price) : NaN;

  const trend = change > 0 ? "text-bid-400" : change < 0 ? "text-ask-400" : "text-paper-300";

  // Bandeau de cotation sur une ligne, facon terminal: defile horizontalement sur petit ecran
  return (
    <section className="flex items-center gap-x-6 overflow-x-auto border-b border-ink-700 bg-ink-900 px-4 py-2">
      <div className="shrink-0">
        <p className="flex items-baseline gap-2">
          <span className="display text-xl text-paper-100">{symbol}</span>
          {summary?.name && <span className="text-xs text-paper-500">{summary.name}</span>}
        </p>
        {summary?.status === "SUSPENDED" && <p className="text-xs text-ask-400">cotation suspendue</p>}
      </div>
      <p className="flex shrink-0 items-baseline gap-2">
        <span className={`num text-2xl font-semibold tracking-tight ${trend}`}>{formatPrice(last)}</span>
        <span className={`num text-sm ${trend}`}>{formatPercent(change)}</span>
      </p>
      <dl className="flex shrink-0 items-center gap-x-6 border-l border-ink-700 pl-6">
        <Stat label="Meilleur achat" value={formatPrice(bestBid)} tone="text-bid-400" />
        <Stat label="Meilleure vente" value={formatPrice(bestAsk)} tone="text-ask-400" />
        <Stat label="Spread" value={formatPrice(bestAsk - bestBid)} />
        <Stat label="Réf." value={formatPrice(reference)} />
        <Stat label="Haut 24 h" value={formatPrice(stats?.high)} />
        <Stat label="Bas 24 h" value={formatPrice(stats?.low)} />
        <Stat label="VWAP" value={formatPrice(stats?.averagePrice)} />
        <Stat label="Volume 24 h" value={formatQty(stats?.volume)} />
        <Stat label="Montant 24 h" value={formatMoney(stats?.turnover)} />
        <Stat label="Exécutions" value={stats ? String(stats.tradeCount) : "—"} />
      </dl>
    </section>
  );
}

function Stat({ label, value, tone = "text-paper-100" }: { label: string; value: string; tone?: string }) {
  return (
    <div className="shrink-0">
      <dt className="text-[11px] text-paper-500">{label}</dt>
      <dd className={`num text-xs ${tone}`}>{value}</dd>
    </div>
  );
}
