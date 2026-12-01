/**
 * The one place numbers are formatted for the screen (design-system skill: no `toFixed`, no browser-locale pipes). es-GT always.
 * Money is integer cents (formatMoney) and quantities integer thousandths (formatQuantity), ADR-0005.
 */
const COUNT = new Intl.NumberFormat('es-GT', { maximumFractionDigits: 0 });

/** A whole number of things, such as the accounts in a drawer: "1,250". */
export function formatCount(value: number): string {
  return COUNT.format(value);
}

const GROUPED = new Intl.NumberFormat('es-GT', { maximumFractionDigits: 0 });
const INSTANT_PARTS = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'America/Guatemala',
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hourCycle: 'h23'
});

/**
 * Integer cents as an amount: `1,234.56`, a minus sign as text for a negative one. Integer arithmetic only, no `toFixed` and no
 * float division of the cents: the whole part is exact up to the API's largest amount.
 */
export function formatMoney(cents: number): string {
  const sign = cents < 0 ? '-' : '';
  const absolute = Math.abs(cents);
  const whole = Math.floor(absolute / 100);
  const fraction = String(absolute % 100).padStart(2, '0');
  return `${sign}${GROUPED.format(whole)}.${fraction}`;
}

/** Integer cents with the currency and the sign before it: `Q 1,234.56`, `-Q 1,234.56` (the charts, components.md "Charts"). */
export function formatAmount(cents: number): string {
  return cents < 0 ? `-Q ${formatMoney(-cents)}` : `Q ${formatMoney(cents)}`;
}

/**
 * The labels of a money axis, one style for the whole axis (the `dataviz` method): in full under Q 10,000 (`Q 2,000`, or with
 * cents when a tick has them), else compact in thousands (`Q 150 mil`) or millions (`Q 1.25 M`) with the fewest decimals that
 * write every tick exactly. Integer arithmetic only: the ticks are integer cents.
 */
export function formatAxisMoney(ticks: readonly number[]): string[] {
  const largest = ticks.reduce((max, tick) => Math.max(max, Math.abs(tick)), 0);
  const signed = (tick: number, text: string) => (tick < 0 ? `-Q ${text}` : `Q ${text}`);
  const full = () =>
    ticks.map((tick) =>
      signed(tick, ticks.every((t) => t % 100 === 0) ? GROUPED.format(Math.abs(tick) / 100) : formatMoney(Math.abs(tick)))
    );
  if (largest < 1_000_000) return full();
  const [unit, suffix] = largest < 100_000_000 ? [100_000, 'mil'] : [100_000_000, 'M'];
  for (let decimals = 0, scale = 1; decimals <= 3; decimals++, scale *= 10) {
    const quantum = unit / scale;
    if (!ticks.every((tick) => tick % quantum === 0)) continue;
    return ticks.map((tick) => {
      if (tick === 0) return 'Q 0';
      const scaled = Math.abs(tick) / quantum;
      const fraction = decimals ? `.${String(scaled % scale).padStart(decimals, '0')}` : '';
      return signed(tick, `${GROUPED.format(Math.floor(scaled / scale))}${fraction} ${suffix}`);
    });
  }
  return full();
}

/**
 * Integer thousandths as a quantity: `1,250` for whole units, `12.5` and `0.25` with the decimals it has (at most three), a minus
 * sign as text. Integer arithmetic only.
 */
export function formatQuantity(thousandths: number): string {
  const sign = thousandths < 0 ? '-' : '';
  const absolute = Math.abs(thousandths);
  const whole = Math.floor(absolute / 1000);
  const fraction = String(absolute % 1000)
    .padStart(3, '0')
    .replace(/0+$/, '');
  return `${sign}${GROUPED.format(whole)}${fraction ? `.${fraction}` : ''}`;
}

/** An ISO date `YYYY-MM-DD` as `DD/MM/YYYY`, by splitting the text: a date has no time zone to shift it. */
export function formatDate(iso: string): string {
  const [year, month, day] = iso.split('-');
  return `${day}/${month}/${year}`;
}

/**
 * An instant (ISO with a zone, as the API sends it) as local time in Guatemala: `18/11/2026 10:54`, a 24-hour clock and the
 * four-digit year (root CLAUDE.md, dates); `18/11/2026 10:54:07` with [seconds] (the audit log). Built from the parts, so no
 * browser's own short style (a two-digit year, "p. m.") leaks in.
 */
export function formatInstant(iso: string, seconds = false): string {
  const parts = Object.fromEntries(INSTANT_PARTS.formatToParts(new Date(iso)).map((part) => [part.type, part.value]));
  const time = `${parts['hour']}:${parts['minute']}${seconds ? `:${parts['second']}` : ''}`;
  return `${parts['day']}/${parts['month']}/${parts['year']} ${time}`;
}

/** Today's date in Guatemala as ISO, whatever the browser's own zone is (UTC-6 all year, no daylight saving). */
export function todayInGuatemala(now: Date = new Date()): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guatemala', year: 'numeric', month: '2-digit', day: '2-digit' }).format(now);
}
