"use client";

import Link from "next/link";
import { AppHeader } from "@/components/AppHeader";
import { INTERVALS } from "@/components/PriceChart";
import { PrefKey, setPref, usePref } from "@/lib/prefs";
import { useSession } from "@/lib/session";
import { Theme, setTheme, useTheme } from "@/lib/theme";

/** Parametres d'affichage, gardes dans ce navigateur. */
export default function SettingsPage() {
  const session = useSession();
  const theme = useTheme();

  return (
    <div className="min-h-screen">
      <AppHeader />
      <main className="mx-auto flex max-w-2xl flex-col gap-4 px-4 py-10">
        <div>
          <h1 className="display text-3xl text-paper-100">Paramètres</h1>
          <p className="mt-1 text-sm text-paper-500">Ces réglages sont enregistrés dans ce navigateur.</p>
        </div>

        <section className="panel">
          <header className="border-b border-ink-700 px-4 py-2">
            <h2 className="panel-title">Apparence</h2>
          </header>
          <Row label="Thème" hint="Le mode sombre fatigue moins les yeux pendant les longues sessions.">
            <Choice<Theme>
              value={theme}
              options={[
                ["dark", "Sombre"],
                ["light", "Clair"],
              ]}
              onChange={setTheme}
              label="Thème"
            />
          </Row>
        </section>

        <section className="panel">
          <header className="border-b border-ink-700 px-4 py-2">
            <h2 className="panel-title">Graphique</h2>
          </header>
          <PrefRow
            prefKey="chartType"
            label="Type par défaut"
            options={[
              ["candles", "Chandeliers"],
              ["line", "Ligne"],
            ]}
          />
          <PrefRow prefKey="chartInterval" label="Intervalle par défaut" options={INTERVALS.map((i) => [i, i])} />
          <PrefRow
            prefKey="chartMa"
            label="Moyennes mobiles (7 et 25)"
            options={[
              ["on", "Affichées"],
              ["off", "Masquées"],
            ]}
          />
        </section>

        <section className="panel">
          <header className="border-b border-ink-700 px-4 py-2">
            <h2 className="panel-title">Trading</h2>
          </header>
          <PrefRow
            prefKey="confirmOrders"
            label="Confirmer avant d'envoyer un ordre"
            options={[
              ["on", "Oui"],
              ["off", "Non"],
            ]}
          />
        </section>

        <section className="panel">
          <header className="border-b border-ink-700 px-4 py-2">
            <h2 className="panel-title">Compte</h2>
          </header>
          <Row
            label={session ? "Profil et mot de passe" : "Non connecté"}
            hint={session ? "Nom affiché, e-mail et changement de mot de passe." : "Connectez-vous pour gérer votre compte."}
          >
            <Link href={session ? "/profil" : "/login"} className="btn">
              {session ? "Ouvrir le profil" : "Se connecter"}
            </Link>
          </Row>
        </section>
      </main>
    </div>
  );
}

function Row({ label, hint, children }: { label: string; hint?: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-b border-ink-700 px-4 py-3 last:border-b-0">
      <div>
        <p className="text-sm text-paper-100">{label}</p>
        {hint && <p className="text-xs text-paper-500">{hint}</p>}
      </div>
      {children}
    </div>
  );
}

function PrefRow({ prefKey, label, options }: { prefKey: PrefKey; label: string; options: [string, string][] }) {
  const value = usePref(prefKey);
  return (
    <Row label={label}>
      <Choice value={value} options={options} onChange={(v) => setPref(prefKey, v)} label={label} />
    </Row>
  );
}

/** Choix exclusif en boutons segmentes. */
function Choice<T extends string>({
  value,
  options,
  onChange,
  label,
}: {
  value: T;
  options: [T, string][];
  onChange: (value: T) => void;
  label: string;
}) {
  return (
    <div role="radiogroup" aria-label={label} className="flex">
      {options.map(([v, text]) => (
        <button
          key={v}
          type="button"
          role="radio"
          aria-checked={value === v}
          onClick={() => onChange(v)}
          className={`num border px-3 py-1 text-xs rounded-none first:rounded-l-md last:rounded-r-md [&:not(:first-child)]:-ml-px ${
            value === v ? "relative border-gold-500 text-paper-100" : "border-ink-600 text-paper-500 hover:text-paper-300"
          }`}
        >
          {text}
        </button>
      ))}
    </div>
  );
}
