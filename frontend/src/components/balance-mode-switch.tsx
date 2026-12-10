import Link from 'next/link'
import { t } from '@/lib/i18n'

export type BalanceMode = 'multi' | 'single'

// Multi-balance is what the menu opens; a single game is one click away.
const MODES: { mode: BalanceMode; href: string; label: string }[] = [
  { mode: 'multi', href: '/balance', label: 'balance.modes.multi' },
  { mode: 'single', href: '/balance/single', label: 'balance.modes.single' },
]

const linkClassFor = (selected: boolean) =>
  `rounded-md px-3 py-1.5 text-sm font-medium ${
    selected
      ? 'bg-slate-900 text-white dark:bg-slate-100 dark:text-slate-900'
      : 'text-slate-600 hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-800'
  }`

/** Moves between multi-balance and a single game; each page keeps what was picked on it. */
export function BalanceModeSwitch({ current }: { current: BalanceMode }) {
  return (
    <nav
      aria-label={t('balance.modes.label')}
      className="inline-flex gap-1 rounded-lg border border-slate-200 bg-white p-0.5 dark:border-slate-700 dark:bg-slate-900"
    >
      {MODES.map(({ mode, href, label }) => (
        <Link
          key={mode}
          href={href}
          aria-current={mode === current ? 'page' : undefined}
          className={linkClassFor(mode === current)}
        >
          {t(label)}
        </Link>
      ))}
    </nav>
  )
}
