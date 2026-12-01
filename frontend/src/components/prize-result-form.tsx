'use client'

import { FormEvent, useState } from 'react'
import { t } from '@/lib/i18n'
import { buildResultWinners, initialResultDrafts, type PrizeResultDraft } from '@/lib/prize-events'
import type { PrizeEvent, PrizeEventResultUpdateRequest } from '@/types/api'

type PrizeResultFormProps = {
  event: PrizeEvent
  busy: boolean
  // How a winner's score reads ("12p", "12경기", "427 채팅").
  formatScore: (value: number) => string
  // Resolves true once saved.
  onSubmit: (payload: PrizeEventResultUpdateRequest) => Promise<boolean>
  onError: (message: string) => void
  onClose: () => void
}

const INPUT_CLASS = 'rounded-md border border-slate-300 px-2 py-1 text-sm dark:border-slate-600 dark:bg-slate-900'
const PRIMARY_BUTTON_CLASS =
  'rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-medium text-white hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white'
const SECONDARY_BUTTON_CLASS =
  'rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800'

/**
 * Corrects a confirmed event: its name and each winner's prize and amount. The winners and their
 * places stay; the backend changes the ledger expenses to match.
 */
export function PrizeResultForm({ event, busy, formatScore, onSubmit, onError, onClose }: PrizeResultFormProps) {
  const [title, setTitle] = useState<string>(event.title)
  const [paidOn, setPaidOn] = useState<string>('')
  const [drafts, setDrafts] = useState<Record<number, PrizeResultDraft>>(() => initialResultDrafts(event.winners))

  const change = (place: number, next: Partial<PrizeResultDraft>) =>
    setDrafts((previous) => ({ ...previous, [place]: { ...previous[place], ...next } }))

  const handleSubmit = async (formEvent: FormEvent<HTMLFormElement>) => {
    formEvent.preventDefault()
    const winners = buildResultWinners(event.winners, drafts)
    if (winners === null) {
      onError(t('prizeEvents.amountInvalid'))
      return
    }
    const before = event.winners.reduce((sum, winner) => sum + winner.amount, 0)
    const after = winners.reduce((sum, winner) => sum + winner.amount, 0)
    if (
      before !== after &&
      !window.confirm(
        t('prizeEvents.resultPrompt', { before: before.toLocaleString('ko-KR'), after: after.toLocaleString('ko-KR') })
      )
    ) {
      return
    }
    await onSubmit({ title: title.trim(), paidOn: paidOn || null, winners })
  }

  return (
    <form
      onSubmit={handleSubmit}
      aria-label={t('prizeEvents.form.editLabel', { title: event.title })}
      className="space-y-3 rounded-lg bg-slate-50 p-3 dark:bg-slate-800/60"
    >
      <div className="grid gap-2 sm:grid-cols-[2fr_1fr] sm:items-end">
        <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
          <span>{t('prizeEvents.form.title')}</span>
          <input value={title} onChange={(change) => setTitle(change.target.value)} maxLength={100} required className={`${INPUT_CLASS} w-full`} />
        </label>
        <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
          <span>{t('prizeEvents.form.newPaidOn')}</span>
          <input type="date" value={paidOn} onChange={(change) => setPaidOn(change.target.value)} className={`${INPUT_CLASS} w-full`} />
        </label>
      </div>
      <ul>
        {event.winners.map((winner) => {
          const name = winner.nickname ?? t('prizeEvents.leftMember')
          return (
            <li
              key={winner.place}
              className="flex flex-wrap items-end gap-x-3 gap-y-2 border-t border-slate-200 py-2 dark:border-slate-700"
            >
              <p className="w-full text-sm sm:w-52">
                <span className="font-semibold text-slate-900 dark:text-slate-100">{t('prizeEvents.place', { place: winner.place })}</span>{' '}
                <span className="text-slate-800 dark:text-slate-200">{name}</span>{' '}
                <span className="text-xs text-slate-500 dark:text-slate-400">{formatScore(winner.points)}</span>
              </p>
              <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
                <span className="block">{t('prizeEvents.table.prize')}</span>
                <input
                  value={drafts[winner.place]?.prize ?? ''}
                  aria-label={t('a11y.fields.ofRow', { row: name, field: t('prizeEvents.table.prize') })}
                  maxLength={100}
                  onChange={(input) => change(winner.place, { prize: input.target.value })}
                  placeholder={t('prizeEvents.table.prizePlaceholder')}
                  className={`${INPUT_CLASS} w-40`}
                />
              </label>
              <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
                <span className="block">{t('prizeEvents.table.amount')}</span>
                <input
                  inputMode="numeric"
                  value={drafts[winner.place]?.amount ?? ''}
                  aria-label={t('a11y.fields.ofRow', { row: name, field: t('prizeEvents.table.amount') })}
                  onChange={(input) => change(winner.place, { amount: input.target.value })}
                  placeholder="0"
                  className={`${INPUT_CLASS} w-28`}
                />
              </label>
            </li>
          )
        })}
      </ul>
      <div className="flex gap-2">
        <button type="submit" disabled={busy} className={PRIMARY_BUTTON_CLASS}>
          {t('prizeEvents.form.save')}
        </button>
        <button type="button" disabled={busy} onClick={onClose} className={SECONDARY_BUTTON_CLASS}>
          {t('prizeEvents.form.close')}
        </button>
      </div>
    </form>
  )
}
