"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { AppHeader } from "@/components/AppHeader";
import { LiveSymbol, TickerTape, changeOf, useLiveSymbols } from "@/components/TickerTape";
import { api, toNumber } from "@/lib/api";
import { formatPercent, formatPrice } from "@/lib/format";
import { useSession } from "@/lib/session";

// Corbeille du New York Stock Exchange, 26 septembre 1963. Photo de Thomas J. O'Halloran (Library of Congress),
// domaine public: https://commons.wikimedia.org/wiki/File:NY_stock_exchange_traders_floor_LC-U9-10548-6.jpg
const HERO_PHOTO =
  "https://upload.wikimedia.org/wikipedia/commons/thumb/e/ea/NY_stock_exchange_traders_floor_LC-U9-10548-6.jpg/1920px-NY_stock_exchange_traders_floor_LC-U9-10548-6.jpg";

/** Parcours reel d'un ordre dans le moteur: c'est une sequence, d'ou la numerotation. */
const STEPS = [
  { title: "Vous passez un ordre", text: "À cours limité ou au marché. Vos fonds ou vos titres sont réservés aussitôt." },
  { title: "Il rejoint le carnet", text: "Classé par prix, puis par heure d'arrivée, et visible de tous en temps réel." },
  { title: "Le moteur l'apparie", text: "Dès que les prix se croisent, l'exécution est totale ou partielle, en quelques millisecondes." },
  { title: "Le règlement suit", text: "Liquidités et titres changent de main, et votre portefeuille se met à jour." },
];

/** Page d'accueil publique. */
export default function LandingPage() {
  const session = useSession();
  const symbols = useLiveSymbols();

  return (
    <div className="min-h-screen">
      <AppHeader />
      <TickerTape />

      <main>
        {/* Bandeau photo: reste sombre dans les deux themes pour garder le titre lisible sur l'image */}
        <section className="theme-dark relative overflow-hidden border-b border-ink-700 bg-ink-950">
          <div
            aria-hidden
            className="absolute inset-0 bg-cover bg-[center_30%] grayscale"
            style={{ backgroundImage: `url(${HERO_PHOTO})` }}
          />
          {/* Voile marine: opaque a gauche sous le texte, plus leger a droite pour laisser voir la corbeille */}
          <div
            aria-hidden
            className="absolute inset-0"
            style={{
              background:
                "linear-gradient(90deg, rgba(8,18,33,0.96) 0%, rgba(8,18,33,0.86) 40%, rgba(8,18,33,0.6) 100%), linear-gradient(180deg, transparent 60%, var(--ink-950) 100%)",
            }}
          />
          <div className="relative mx-auto grid max-w-7xl items-center gap-14 px-6 py-20 lg:grid-cols-[1fr_1.1fr] lg:py-36">
            <div className="rise">
              <h1 className="display text-5xl text-paper-100 sm:text-6xl xl:text-[4.5rem]">
                Le marché d&apos;actions, sans le risque.
              </h1>
              <p className="mt-7 max-w-lg text-lg leading-relaxed text-paper-300">
                Un moteur d&apos;appariement réel, un carnet d&apos;ordres en direct et 100&nbsp;000&nbsp;$ fictifs pour
                apprendre à investir comme un professionnel.
              </p>
              <div className="mt-10 flex flex-wrap items-center gap-6">
                <Link href="/marche" className="btn-primary px-6 py-3 text-base">
                  Ouvrir le marché
                </Link>
                {!session && (
                  <Link
                    href="/login?mode=register"
                    className="text-sm text-paper-300 underline decoration-ink-500 underline-offset-4 transition-colors hover:text-paper-100 hover:decoration-gold-500"
                  >
                    Créer un compte gratuit
                  </Link>
                )}
              </div>
            </div>

            <div className="rise [animation-delay:150ms]">
              <MarketOverview symbols={symbols} />
            </div>
          </div>
          <p className="absolute bottom-3 right-6 text-[11px] text-paper-500">
            Corbeille du New York Stock Exchange, 1963. Photo T. J. O&apos;Halloran, Library of Congress.
          </p>
        </section>

        <section className="mx-auto max-w-7xl px-6 py-24">
          <div className="max-w-xl">
            <h2 className="display text-4xl text-paper-100">Le trajet d&apos;un ordre</h2>
            <p className="mt-3 text-paper-500">Ce qui se passe entre votre clic et l&apos;exécution.</p>
          </div>
          <ol className="mt-14 grid gap-10 md:grid-cols-2 lg:grid-cols-4 lg:gap-0">
            {STEPS.map((s, i) => (
              <li key={s.title} className="border-t border-ink-600 pt-6 lg:pr-8">
                <span className="display text-3xl text-gold-500">{i + 1}</span>
                <h3 className="mt-4 font-medium text-paper-100">{s.title}</h3>
                <p className="mt-2 text-sm leading-relaxed text-paper-500">{s.text}</p>
              </li>
            ))}
          </ol>
        </section>

        <section className="border-y border-ink-700 bg-ink-900">
          <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-8 px-6 py-16">
            <div>
              <h2 className="display text-4xl text-paper-100">Votre premier ordre vous attend.</h2>
              <p className="mt-3 text-paper-500">Consultez le marché librement, ou connectez-vous pour négocier.</p>
            </div>
            <Link href={session ? "/marche" : "/login"} className="btn-primary px-6 py-3 text-base">
              {session ? "Aller au marché" : "Se connecter"}
            </Link>
          </div>
        </section>
      </main>

      <footer className="mx-auto grid max-w-7xl gap-10 px-6 py-14 text-sm sm:grid-cols-[2fr_1fr_1fr]">
        <div>
          <p className="display text-xl text-paper-100">
            StockXchange<span className="text-gold-500">Sim</span>
          </p>
          <p className="mt-3 max-w-sm text-paper-500">
            Marché simulé à but pédagogique. Les cours, les ordres et les fonds sont fictifs.
          </p>
        </div>
        <nav aria-label="Plateforme">
          <p className="font-medium text-paper-100">Plateforme</p>
          <ul className="mt-3 space-y-2 text-paper-500">
            <li><Link href="/marche" className="transition-colors hover:text-paper-100">Marché</Link></li>
            <li><Link href="/historique" className="transition-colors hover:text-paper-100">Historique</Link></li>
            <li><Link href="/parametres" className="transition-colors hover:text-paper-100">Paramètres</Link></li>
          </ul>
        </nav>
        <nav aria-label="Compte">
          <p className="font-medium text-paper-100">Compte</p>
          <ul className="mt-3 space-y-2 text-paper-500">
            <li><Link href="/login" className="transition-colors hover:text-paper-100">Se connecter</Link></li>
            <li><Link href="/login?mode=register" className="transition-colors hover:text-paper-100">Créer un compte</Link></li>
            <li><Link href="/profil" className="transition-colors hover:text-paper-100">Profil</Link></li>
          </ul>
        </nav>
      </footer>
    </div>
  );
}

/** Apercu du marche: cours, tendance de la seance et variation de chaque titre. */
function MarketOverview({ symbols }: { symbols: LiveSymbol[] | null }) {
  const trends = useTrends(symbols?.map((s) => s.symbol) ?? []);

  return (
    <div className="panel shadow-[0_40px_90px_-30px_rgba(0,0,0,0.55)]">
      <header className="flex items-baseline justify-between border-b border-ink-700 px-6 py-4">
        <h2 className="display text-xl text-paper-100">Aperçu du marché</h2>
        <span className="flex items-center gap-2 text-xs text-paper-500">
          <span className="h-1.5 w-1.5 rounded-full bg-bid-500" aria-hidden />
          Cours en direct
        </span>
      </header>
      <table className="w-full text-sm">
        <caption className="sr-only">Cours en direct de chaque titre</caption>
        <thead>
          <tr className="text-left text-xs text-paper-500">
            <th className="px-6 py-3 font-normal">Titre</th>
            <th className="hidden px-2 py-3 font-normal sm:table-cell">Séance</th>
            <th className="px-2 py-3 text-right font-normal">Dernier</th>
            <th className="px-6 py-3 text-right font-normal">Variation</th>
          </tr>
        </thead>
        <tbody>
          {symbols === null && (
            <tr>
              <td colSpan={4} className="px-6 py-10 text-center text-paper-500">
                Chargement des cours…
              </td>
            </tr>
          )}
          {symbols?.length === 0 && (
            <tr>
              <td colSpan={4} className="px-6 py-10 text-center text-paper-500">
                Les cours ne sont pas disponibles. Lancez le backend puis rechargez la page.
              </td>
            </tr>
          )}
          {symbols?.map((s) => {
            const change = changeOf(s);
            const price = formatPrice(s.lastPrice ?? s.referencePrice);
            const tone = change > 0 ? "bid" : change < 0 ? "ask" : "";
            return (
              // key sur le prix: la ligne est recreee a chaque changement, ce qui relance l'eclair
              <tr
                key={`${s.symbol}-${price}`}
                className={`border-t border-ink-700 transition-colors hover:bg-ink-800 ${s.tick ? `flash-${s.tick}` : ""}`}
              >
                <td className="px-6 py-4">
                  <Link href="/marche" className="block">
                    <span className="font-semibold text-paper-100">{s.symbol}</span>
                    <span className="block text-xs text-paper-500">{s.name}</span>
                  </Link>
                </td>
                <td className="hidden px-2 py-4 sm:table-cell">
                  <Sparkline values={trends[s.symbol]} up={change >= 0} />
                </td>
                <td className="num px-2 py-4 text-right text-base text-paper-100">{price}</td>
                <td className="px-6 py-4 text-right">
                  <span
                    className={`num inline-block min-w-[4.75rem] rounded px-2 py-1 text-xs ${
                      tone === "bid"
                        ? "bg-bid-500/15 text-bid-400"
                        : tone === "ask"
                          ? "bg-ask-500/15 text-ask-400"
                          : "bg-ink-800 text-paper-500"
                    }`}
                  >
                    {formatPercent(change)}
                  </span>
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

/** Clotures des chandeliers 5 min de chaque titre, rechargees toutes les 30 s. */
function useTrends(symbols: string[]) {
  const [trends, setTrends] = useState<Record<string, number[]>>({});
  const key = symbols.join(",");
  useEffect(() => {
    if (!key) return;
    const load = () =>
      Promise.all(
        key.split(",").map((s) =>
          api
            .candles(s, "5m")
            .then((c) => [s, c.map((x) => toNumber(x.close))] as const)
            .catch(() => [s, [] as number[]] as const),
        ),
      ).then((entries) => setTrends(Object.fromEntries(entries)));
    load();
    const id = window.setInterval(load, 30_000);
    return () => window.clearInterval(id);
  }, [key]);
  return trends;
}

/** Courbe miniature; une ligne plate tant qu'il n'y a pas assez de points. */
function Sparkline({ values = [], up }: { values?: number[]; up: boolean }) {
  const W = 96;
  const H = 28;
  const pts = values.length >= 2 ? values : [0, 0];
  const min = Math.min(...pts);
  const span = Math.max(...pts) - min || 1;
  const d = pts
    .map((v, i) => `${i ? "L" : "M"}${((i / (pts.length - 1)) * W).toFixed(1)},${(H - 2 - ((v - min) / span) * (H - 4)).toFixed(1)}`)
    .join(" ");
  const color = values.length < 2 ? "var(--ink-600)" : up ? "var(--bid-500)" : "var(--ask-500)";
  return (
    <svg viewBox={`0 0 ${W} ${H}`} className="h-7 w-24" aria-hidden>
      <path d={d} fill="none" stroke={color} strokeWidth={1.5} strokeLinejoin="round" strokeLinecap="round" />
    </svg>
  );
}
