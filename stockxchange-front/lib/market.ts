import { OrderBookResponse, OrderSide, toNumber } from "./api";

/** Calculs du terminal de trading, sans React: testes dans market.test.ts. */

export interface PriceAlert {
  id: string;
  symbol: string;
  price: number;
  /** Sens attendu, fixe a la creation selon le cours du moment. */
  direction: "above" | "below";
}

/** Vrai si le cours a atteint le seuil de l'alerte. */
export function isTriggered(alert: PriceAlert, last: number) {
  return alert.direction === "above" ? last >= alert.price : last <= alert.price;
}

/** Cout estime d'un ordre MARKET en consommant le carnet oppose niveau par niveau. */
export function estimateMarket(book: OrderBookResponse | null, side: OrderSide, qty: number) {
  const levels = side === "BUY" ? book?.asks ?? [] : book?.bids ?? [];
  let remaining = qty;
  let total = 0;
  for (const level of levels) {
    if (remaining <= 0) break;
    const take = Math.min(remaining, toNumber(level.totalQuantity));
    total += take * toNumber(level.price);
    remaining -= take;
  }
  return { total, filled: qty - remaining, shortfall: remaining };
}

/**
 * Plus grande quantite achetable au marche avec `cash`: le serveur bloque quantite x prix
 * du dernier niveau a consommer, donc on teste chaque niveau comme pire prix.
 */
export function maxMarketBuy(book: OrderBookResponse | null, cash: number) {
  let cumulative = 0;
  let best = 0;
  for (const level of book?.asks ?? []) {
    const before = cumulative;
    cumulative += toNumber(level.totalQuantity);
    const qty = Math.min(cumulative, Math.floor(cash / toNumber(level.price)));
    if (qty <= before) break;
    best = qty;
  }
  return best;
}

/** Moyenne mobile simple des clotures; vide tant qu'il n'y a pas `period` points. */
export function sma<T>(bars: { time: T; close: number }[], period: number) {
  const out: { time: T; value: number }[] = [];
  let sum = 0;
  bars.forEach((b, i) => {
    sum += b.close;
    if (i >= period) sum -= bars[i - period].close;
    if (i >= period - 1) out.push({ time: b.time, value: sum / period });
  });
  return out;
}

