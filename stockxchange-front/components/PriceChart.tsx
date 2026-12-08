"use client";

import { useEffect, useRef, useState } from "react";
import {
  CandlestickSeries,
  ColorType,
  CrosshairMode,
  HistogramSeries,
  LineSeries,
  createChart,
  type IChartApi,
  type ISeriesApi,
  type SeriesType,
  type UTCTimestamp,
} from "lightweight-charts";
import { Candle, toNumber } from "@/lib/api";
import { formatPercent, formatPrice, formatQty } from "@/lib/format";
import { useTheme } from "@/lib/theme";
import { setPref, usePref } from "@/lib/prefs";

export const INTERVALS = ["1m", "5m", "15m", "1h"] as const;
export type CandleInterval = (typeof INTERVALS)[number];

type ChartType = "candles" | "line";

/** Moyennes mobiles proposees: periode (en chandeliers) et couleur (variable CSS). */
const MAS = [
  { period: 7, color: "--gold-400" },
  { period: 25, color: "--paper-500" },
] as const;

interface Bar {
  time: UTCTimestamp;
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
}

// lightweight-charts affiche les heures en UTC: on decale de l'offset local pour lire l'heure du navigateur.
function toBars(candles: Candle[]): Bar[] {
  return candles.map((c) => {
    const ms = new Date(c.start).getTime();
    return {
      time: Math.floor(ms / 1000 - new Date(ms).getTimezoneOffset() * 60) as UTCTimestamp,
      open: toNumber(c.open),
      high: toNumber(c.high),
      low: toNumber(c.low),
      close: toNumber(c.close),
      volume: toNumber(c.volume),
    };
  });
}

/** Moyenne mobile simple des clotures; vide tant qu'il n'y a pas `period` points. */
export function sma(bars: Bar[], period: number) {
  const out: { time: UTCTimestamp; value: number }[] = [];
  let sum = 0;
  bars.forEach((b, i) => {
    sum += b.close;
    if (i >= period) sum -= bars[i - period].close;
    if (i >= period - 1) out.push({ time: b.time, value: sum / period });
  });
  return out;
}

/** Nombre de chandeliers affiches a l'ouverture: assez pour remplir la largeur sans les ecraser. */
const VISIBLE_BARS = 120;

/** Cadre les derniers chandeliers sur toute la largeur (moins de VISIBLE_BARS: tous, etires). */
function frameRecent(chart: IChartApi, count: number) {
  const n = Math.min(count, VISIBLE_BARS);
  chart.timeScale().setVisibleLogicalRange({ from: count - n - 0.5, to: count - 1 + 3 });
}

function cssVar(name: string) {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
}

/**
 * Graphique de cours: chandeliers (ou ligne), volume, moyennes mobiles,
 * reticule avec detail OHLC, zoom a la molette et deplacement au glisser.
 */
export function PriceChart({
  symbol,
  candles,
  interval,
  onIntervalChange,
}: {
  symbol: string;
  candles: Candle[];
  interval: CandleInterval;
  onIntervalChange: (interval: CandleInterval) => void;
}) {
  const theme = useTheme();
  const type = usePref("chartType") as ChartType;
  const setType = (value: ChartType) => setPref("chartType", value);
  const showMa = usePref("chartMa") === "on";
  const [hoveredTime, setHoveredTime] = useState<number | null>(null);

  const container = useRef<HTMLDivElement>(null);
  const chartRef = useRef<IChartApi | null>(null);
  const series = useRef<{
    price: ISeriesApi<SeriesType>;
    volume: ISeriesApi<"Histogram">;
    mas: ISeriesApi<"Line">[];
  } | null>(null);
  const framed = useRef<string | null>(null); // symbole|intervalle deja cadre sur ce graphique

  const bars = toBars(candles);
  const enough = bars.length >= 2;

  // Creation du graphique: refaite au changement de theme ou de type (les couleurs sont lues dans le CSS)
  useEffect(() => {
    if (!enough || !container.current) return;
    const up = cssVar("--bid-500");
    const down = cssVar("--ask-500");
    const chart = createChart(container.current, {
      autoSize: true,
      layout: {
        background: { type: ColorType.Solid, color: "transparent" },
        textColor: cssVar("--paper-500"),
        fontFamily: "var(--font-plex-mono), ui-monospace, monospace",
        fontSize: 11,
        attributionLogo: false,
      },
      grid: {
        vertLines: { color: cssVar("--ink-800") },
        horzLines: { color: cssVar("--ink-800") },
      },
      crosshair: { mode: CrosshairMode.Normal },
      rightPriceScale: { borderColor: cssVar("--ink-700") },
      timeScale: { borderColor: cssVar("--ink-700"), timeVisible: true, secondsVisible: false, barSpacing: 10, rightOffset: 6 },
      localization: { locale: "fr-FR", priceFormatter: (p: number) => formatPrice(p) },
    });

    const price =
      type === "candles"
        ? chart.addSeries(CandlestickSeries, {
            upColor: up,
            downColor: down,
            borderVisible: false,
            wickUpColor: up,
            wickDownColor: down,
          })
        : chart.addSeries(LineSeries, { color: cssVar("--gold-500"), lineWidth: 2 });
    price.priceScale().applyOptions({ scaleMargins: { top: 0.08, bottom: 0.3 } });

    // Volume en surimpression dans le quart bas, sur sa propre echelle
    const volume = chart.addSeries(HistogramSeries, {
      priceScaleId: "",
      priceFormat: { type: "volume" },
      lastValueVisible: false,
      priceLineVisible: false,
    });
    volume.priceScale().applyOptions({ scaleMargins: { top: 0.78, bottom: 0 } });

    const mas = MAS.map((m) =>
      chart.addSeries(LineSeries, {
        color: cssVar(m.color),
        lineWidth: 1,
        lastValueVisible: false,
        priceLineVisible: false,
        crosshairMarkerVisible: false,
      }),
    );

    chart.subscribeCrosshairMove((param) => {
      setHoveredTime(typeof param.time === "number" ? param.time : null);
    });

    chartRef.current = chart;
    series.current = { price, volume, mas };
    framed.current = null;
    return () => {
      chart.remove();
      chartRef.current = null;
      series.current = null;
    };
  }, [enough, theme, type]);


  // Donnees: mises a jour sans recreer le graphique, pour garder le zoom en cours
  useEffect(() => {
    const s = series.current;
    if (!s) return;
    const up = cssVar("--bid-500");
    const down = cssVar("--ask-500");
    s.price.setData(
      type === "candles"
        ? bars.map(({ time, open, high, low, close }) => ({ time, open, high, low, close }))
        : bars.map((b) => ({ time: b.time, value: b.close })),
    );
    s.volume.setData(
      bars.map((b) => ({
        time: b.time,
        value: b.volume,
        color: `${b.close >= b.open ? up : down}59`, // hex des tokens + alpha ~35% (le canvas ignore color-mix)
      })),
    );
    MAS.forEach((m, i) => s.mas[i].setData(showMa ? sma(bars, m.period) : []));
    // Cadrage une seule fois par symbole/intervalle: ensuite on respecte le zoom de l'utilisateur
    const key = `${symbol}|${interval}`;
    if (framed.current !== key && chartRef.current) {
      frameRecent(chartRef.current, bars.length);
      framed.current = key;
    }
    // bars est recalcule a chaque rendu: on suit les chandeliers recus
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [candles, showMa, theme, type]);


  const shown = bars.find((b) => b.time === hoveredTime) ?? bars[bars.length - 1];
  const change = shown ? ((shown.close - shown.open) / shown.open) * 100 : 0;
  const shownTime = shown
    ? new Date(shown.time * 1000).toLocaleString("fr-FR", {
        timeZone: "UTC",
        day: "2-digit",
        month: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
      })
    : "";

  const toggle = (active: boolean) =>
    `num border px-1.5 py-0.5 text-xs ${
      active ? "border-paper-300 text-paper-100" : "border-ink-600 text-paper-500 hover:border-ink-500"
    }`;

  return (
    <section className="panel">
      <header className="flex flex-wrap items-center justify-between gap-2 border-b border-ink-700 px-3 py-2">
        <h2 className="panel-title">Graphique — {symbol}</h2>
        <div className="flex flex-wrap items-center gap-3">
          <div className="flex gap-1" role="group" aria-label="Type de graphique">
            <button type="button" onClick={() => setType("candles")} aria-pressed={type === "candles"} className={toggle(type === "candles")}>
              Chandeliers
            </button>
            <button type="button" onClick={() => setType("line")} aria-pressed={type === "line"} className={toggle(type === "line")}>
              Ligne
            </button>
          </div>
          <button type="button" onClick={() => setPref("chartMa", showMa ? "off" : "on")} aria-pressed={showMa} className={toggle(showMa)}>
            MM {MAS.map((m) => m.period).join("/")}
          </button>
          <div className="flex gap-1" role="group" aria-label="Intervalle">
            {INTERVALS.map((i) => (
              <button key={i} type="button" onClick={() => onIntervalChange(i)} aria-pressed={interval === i} className={toggle(interval === i)}>
                {i}
              </button>
            ))}
          </div>
          <button
            type="button"
            onClick={() => chartRef.current && frameRecent(chartRef.current, bars.length)}
            disabled={!enough}
            className="btn btn-sm"
            title="Revenir aux derniers chandeliers"
          >
            Ajuster
          </button>
        </div>
      </header>

      {!enough ? (
        <p className="px-3 py-10 text-center text-sm text-paper-500">
          Pas encore assez d&apos;exécutions pour tracer le graphique. Passez quelques ordres !
        </p>
      ) : (
        <div className="px-3 pb-2 pt-2">
          <div className="num mb-1 flex flex-wrap gap-x-3 text-xs text-paper-500" aria-live="off">
            <span className="text-paper-300">{shownTime}</span>
            <span>O <span className="text-paper-100">{formatPrice(shown.open)}</span></span>
            <span>H <span className="text-paper-100">{formatPrice(shown.high)}</span></span>
            <span>B <span className="text-paper-100">{formatPrice(shown.low)}</span></span>
            <span>C <span className="text-paper-100">{formatPrice(shown.close)}</span></span>
            <span className={change >= 0 ? "text-bid-400" : "text-ask-400"}>{formatPercent(change)}</span>
            <span>Vol <span className="text-paper-100">{formatQty(shown.volume)}</span></span>
            {showMa && (
              <span className="ml-auto flex gap-3">
                {MAS.filter((m) => bars.length >= m.period).map((m) => (
                  <span key={m.period} style={{ color: `var(${m.color})` }}>
                    MM{m.period}
                  </span>
                ))}
              </span>
            )}
          </div>
          <div
            ref={container}
            className="h-80 w-full xl:h-[30rem]"
            role="img"
            aria-label={`Cours de ${symbol} par intervalle de ${interval}, de ${formatPrice(bars[0].close)} à ${formatPrice(bars[bars.length - 1].close)}. Molette pour zoomer, glisser pour se déplacer.`}
          />
        </div>
      )}
    </section>
  );
}
