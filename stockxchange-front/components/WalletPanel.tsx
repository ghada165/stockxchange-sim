"use client";

import { MarketSummary, toNumber, WalletResponse } from "@/lib/api";
import { formatMoney, formatPercent, formatPrice, formatQty } from "@/lib/format";

export function WalletPanel({
  wallet,
  owner,
  prices,
}: {
  wallet: WalletResponse | null;
  owner: string;
  prices: MarketSummary[];
}) {
  const priceOf = (symbol: string) => {
    const s = prices.find((p) => p.symbol === symbol);
    return toNumber(s?.lastPrice ?? s?.referencePrice);
  };
  // PRU tenu par le serveur a chaque achat (null: position sans historique connu)
  const costOf = (p: WalletResponse["positions"][number]) => toNumber(p.averageCost);
  const totalPnl =
    wallet?.positions.reduce((sum, p) => {
      const cost = costOf(p);
      return Number.isFinite(cost) ? sum + (priceOf(p.symbol) - cost) * toNumber(p.quantity) : sum;
    }, 0) ?? 0;
  const holdingsValue =
    wallet?.positions.reduce((sum, p) => sum + toNumber(p.quantity) * (priceOf(p.symbol) || 0), 0) ?? 0;
  const totalValue = toNumber(wallet?.balance) + holdingsValue;

  return (
    <section className="panel">
      <header className="flex items-center justify-between border-b border-ink-700 px-3 py-2">
        <h2 className="panel-title">Portefeuille</h2>
        <span className="text-xs text-paper-300">{owner}</span>
      </header>

      {!wallet ? (
        <p className="p-3 text-sm text-paper-500">Chargement…</p>
      ) : (
        <div className="flex flex-col gap-1.5 p-3 text-sm">
          <Row label="Valeur totale" value={formatMoney(totalValue)} highlight />
          <Row label="Cash disponible" value={formatMoney(wallet.availableBalance)} />
          <Row label="Cash bloqué (ordres)" value={formatMoney(wallet.lockedBalance)} />
          <div className="flex justify-between">
            <span className="text-paper-500">Plus ou moins-value latente</span>
            <span className={`num ${totalPnl > 0 ? "text-bid-400" : totalPnl < 0 ? "text-ask-400" : "text-paper-100"}`}>
              {totalPnl > 0 ? "+" : ""}
              {formatMoney(totalPnl)}
            </span>
          </div>

          <table className="mt-2 w-full border-t border-ink-700 text-sm">
            <caption className="pt-2 text-left text-xs text-paper-500">Positions</caption>
            <thead>
              <tr className="text-xs text-paper-500">
                <th className="py-1 text-left font-normal">Titre</th>
                <th className="py-1 text-right font-normal">Qté</th>
                <th className="py-1 text-right font-normal" title="Prix de revient unitaire">PRU</th>
                <th className="py-1 text-right font-normal">Valeur</th>
                <th className="py-1 text-right font-normal">+/−</th>
              </tr>
            </thead>
            <tbody>
              {wallet.positions.map((p) => {
                const cost = costOf(p);
                const pnlPct = ((priceOf(p.symbol) - cost) / cost) * 100;
                const tone = pnlPct > 0 ? "text-bid-400" : pnlPct < 0 ? "text-ask-400" : "text-paper-500";
                return (
                  <tr key={p.symbol} title={`${formatQty(p.lockedQuantity)} bloqué(s) par des ordres`}>
                    <td className="py-0.5 text-paper-300">{p.symbol}</td>
                    <td className="num py-0.5 text-right text-paper-100">{formatQty(p.quantity)}</td>
                    <td className="num py-0.5 text-right text-paper-500">{formatPrice(cost)}</td>
                    <td className="num py-0.5 text-right text-paper-300">
                      {formatMoney(toNumber(p.quantity) * priceOf(p.symbol))}
                    </td>
                    <td className={`num py-0.5 text-right text-xs ${tone}`}>{formatPercent(pnlPct)}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function Row({ label, value, highlight = false }: { label: string; value: string; highlight?: boolean }) {
  return (
    <div className="flex justify-between">
      <span className="text-paper-500">{label}</span>
      <span className={`num ${highlight ? "text-gold-400" : "text-paper-100"}`}>{value}</span>
    </div>
  );
}
