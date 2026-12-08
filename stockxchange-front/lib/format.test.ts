import { describe, expect, it } from "vitest";
import { formatPercent, formatPrice } from "./format";

// Intl fr-FR separe les milliers par une espace insecable etroite: on la normalise
const plain = (s: string) => s.replace(/[\u202f\u00a0]/g, " ");

describe("formatPrice", () => {
  it("affiche deux decimales a la francaise", () => {
    expect(plain(formatPrice(1234.5))).toBe("1 234,50");
  });
  it("affiche un tiret pour une valeur absente", () => {
    expect(formatPrice(null)).toBe("—");
  });
});

describe("formatPercent", () => {
  it("signe les variations non nulles", () => {
    expect(plain(formatPercent(1.234))).toBe("+1,23 %");
    expect(plain(formatPercent(-0.5))).toMatch(/^-0,50 %$/);
    expect(plain(formatPercent(0))).toBe("0,00 %");
  });
});
