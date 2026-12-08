import { describe, expect, it } from "vitest";
import type { OrderBookResponse } from "./api";
import { estimateMarket, isTriggered, maxMarketBuy, sma } from "./market";

const book = {
  symbol: "AAPL",
  bids: [{ price: 99, totalQuantity: 5, orderCount: 1 }],
  asks: [
    { price: 100, totalQuantity: 10, orderCount: 1 },
    { price: 110, totalQuantity: 10, orderCount: 1 },
  ],
} as unknown as OrderBookResponse;

describe("estimateMarket", () => {
  it("consomme le carnet oppose niveau par niveau", () => {
    expect(estimateMarket(book, "BUY", 15)).toEqual({ total: 10 * 100 + 5 * 110, filled: 15, shortfall: 0 });
  });
  it("signale la quantite sans contrepartie", () => {
    expect(estimateMarket(book, "SELL", 8)).toEqual({ total: 5 * 99, filled: 5, shortfall: 3 });
  });
});

describe("maxMarketBuy", () => {
  it("reste dans le carnet du premier niveau si le cash le permet", () => {
    expect(maxMarketBuy(book, 1000)).toBe(10);
  });
  it("tient compte du blocage au prix du pire niveau atteint", () => {
    // 15 actions: pire prix 110, 15 x 110 = 1650 <= 1700; 16 x 110 = 1760 > 1700
    expect(maxMarketBuy(book, 1700)).toBe(15);
  });
  it("ne depasse pas la liquidite du carnet", () => {
    expect(maxMarketBuy(book, 1_000_000)).toBe(20);
  });
  it("renvoie 0 sans carnet ou sans cash", () => {
    expect(maxMarketBuy(null, 1000)).toBe(0);
    expect(maxMarketBuy(book, 50)).toBe(0);
  });
});

describe("isTriggered", () => {
  const alert = { id: "a", symbol: "AAPL", price: 100 };
  it("declenche une alerte haussiere a partir du seuil", () => {
    expect(isTriggered({ ...alert, direction: "above" }, 99.99)).toBe(false);
    expect(isTriggered({ ...alert, direction: "above" }, 100)).toBe(true);
  });
  it("declenche une alerte baissiere a partir du seuil", () => {
    expect(isTriggered({ ...alert, direction: "below" }, 100.01)).toBe(false);
    expect(isTriggered({ ...alert, direction: "below" }, 100)).toBe(true);
  });
});

describe("sma", () => {
  it("moyenne glissante, vide tant qu'il manque des points", () => {
    const bars = [1, 2, 3, 4].map((close, time) => ({ time, close }));
    expect(sma(bars, 3)).toEqual([
      { time: 2, value: 2 },
      { time: 3, value: 3 },
    ]);
    expect(sma(bars, 5)).toEqual([]);
  });
});
