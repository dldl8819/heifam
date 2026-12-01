'use client'

import { FormEvent, useEffect, useMemo, useState } from 'react'
import { apiClient } from '@/lib/api'
import { t } from '@/lib/i18n'
import { parseManualEntries, type PrizeEventFormValues } from '@/lib/prize-events'
import type { PlayerRosterItem, PrizeEventCreateRequest, PrizeEventMetric } from '@/types/api'

type PrizeEventFormProps = {
  groupId: number
  initialValues: PrizeEventFormValues
  submitLabel: string
  busy: boolean
  // Resolves true once saved.
  onSubmit: (payload: PrizeEventCreateRequest) => Promise<boolean>
  // Keep it stable (a state setter): the roster read depends on it.
  onError: (message: string) => void
  // Editing: the form closes without saving.
  onClose?: () => void
  // Editing: names the event the form changes, and the note on what an edit replaces.
  editingTitle?: string
}

const INPUT_CLASS = 'rounded-md border border-slate-300 px-2 py-1 text-sm dark:border-slate-600 dark:bg-slate-900'
const PRIMARY_BUTTON_CLASS =
  'rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-medium text-white hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white'
const SECONDARY_BUTTON_CLASS =
  'rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800'

/** Starts a prize event, or edits one before its winners are confirmed. */
export function PrizeEventForm({
  groupId,
  initialValues,
  submitLabel,
  busy,
  onSubmit,
  onError,
  onClose,
  editingTitle,
}: PrizeEventFormProps) {
  const [values, setValues] = useState<PrizeEventFormValues>(initialValues)
  const [roster, setRoster] = useState<PlayerRosterItem[] | null>(null)
  const editing = editingTitle !== undefined

  const change = (next: Partial<PrizeEventFormValues>) => setValues((previous) => ({ ...previous, ...next }))

  // The roster names what is pasted for a MANUAL event; read once, when that kind is picked.
  useEffect(() => {
    if (values.metric !== 'MANUAL' || roster !== null) {
      return
    }
    let cancelled = false
    apiClient
      .getGroupPlayers(groupId)
      .then((players) => {
        if (!cancelled) {
          setRoster(players)
        }
      })
      .catch(() => {
        if (!cancelled) {
          onError(t('prizeEvents.form.rosterError'))
        }
      })
    return () => {
      cancelled = true
    }
  }, [groupId, values.metric, roster, onError])

  const manual = useMemo(() => parseManualEntries(values.manualText, roster ?? []), [values.manualText, roster])
  const manualProblems = [
    manual.unknown.length > 0 ? t('prizeEvents.form.manualUnknown', { names: manual.unknown.join(', ') }) : null,
    manual.repeated.length > 0 ? t('prizeEvents.form.manualRepeated', { names: manual.repeated.join(', ') }) : null,
    manual.unreadable.length > 0 ? t('prizeEvents.form.manualUnreadable', { lines: manual.unreadable.join(' / ') }) : null,
  ].filter((problem): problem is string => problem !== null)

  const handleSubmit = async (formEvent: FormEvent<HTMLFormElement>) => {
    formEvent.preventDefault()
    if (values.metric === 'MANUAL' && (manual.entries.length === 0 || manualProblems.length > 0)) {
      onError(manualProblems[0] ?? t('prizeEvents.form.manualEmpty'))
      return
    }
    const saved = await onSubmit({
      title: values.title.trim(),
      periodStart: values.periodStart,
      periodEnd: values.periodEnd,
      winnerCount: Number(values.winnerCount),
      metric: values.metric,
      ...(values.metric === 'MANUAL' ? { unitLabel: values.unitLabel.trim(), entries: manual.entries } : {}),
    })
    if (saved && !editing) {
      change({ title: '', manualText: '' })
    }
  }

  return (
    <form
      onSubmit={handleSubmit}
      aria-label={editing ? t('prizeEvents.form.editLabel', { title: editingTitle }) : undefined}
      className="grid gap-2 rounded-lg bg-slate-50 p-3 dark:bg-slate-800/60 sm:grid-cols-[2fr_1fr_1fr_auto_auto_auto] sm:items-end"
    >
      <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
        <span>{t('prizeEvents.form.title')}</span>
        <input value={values.title} onChange={(event) => change({ title: event.target.value })} maxLength={100} required className={`${INPUT_CLASS} w-full`} placeholder={t('prizeEvents.form.titlePlaceholder')} />
      </label>
      <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
        <span>{t('prizeEvents.form.start')}</span>
        <input type="date" value={values.periodStart} onChange={(event) => change({ periodStart: event.target.value })} required className={`${INPUT_CLASS} w-full`} />
      </label>
      <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
        <span>{t('prizeEvents.form.end')}</span>
        <input type="date" value={values.periodEnd} onChange={(event) => change({ periodEnd: event.target.value })} required className={`${INPUT_CLASS} w-full`} />
      </label>
      <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
        <span>{t('prizeEvents.form.metric')}</span>
        <select value={values.metric} onChange={(event) => change({ metric: event.target.value as PrizeEventMetric })} className={`${INPUT_CLASS} w-full`}>
          <option value="POINTS">{t('prizeEvents.form.metricPoints')}</option>
          <option value="GAMES">{t('prizeEvents.form.metricGames')}</option>
          <option value="MANUAL">{t('prizeEvents.form.metricManual')}</option>
        </select>
      </label>
      <label className="space-y-1 text-xs text-slate-600 dark:text-slate-300">
        <span>{t('prizeEvents.form.winners')}</span>
        <input type="number" min={1} max={20} value={values.winnerCount} onChange={(event) => change({ winnerCount: event.target.value })} required className={`${INPUT_CLASS} w-20`} />
      </label>
      <div className="flex gap-2">
        <button type="submit" disabled={busy} className={PRIMARY_BUTTON_CLASS}>
          {submitLabel}
        </button>
        {onClose && (
          <button type="button" disabled={busy} onClick={onClose} className={SECONDARY_BUTTON_CLASS}>
            {t('prizeEvents.form.close')}
          </button>
        )}
      </div>
      {values.metric === 'MANUAL' && (
        <div className="space-y-2 sm:col-span-full">
          <label className="block space-y-1 text-xs text-slate-600 dark:text-slate-300">
            <span>{t('prizeEvents.form.unit')}</span>
            <input value={values.unitLabel} onChange={(event) => change({ unitLabel: event.target.value })} maxLength={20} required className={`${INPUT_CLASS} w-32`} />
          </label>
          <label className="block space-y-1 text-xs text-slate-600 dark:text-slate-300">
            <span>{t('prizeEvents.form.manualEntries')}</span>
            <textarea
              value={values.manualText}
              onChange={(event) => change({ manualText: event.target.value })}
              rows={6}
              placeholder={t('prizeEvents.form.manualPlaceholder')}
              className={`${INPUT_CLASS} w-full font-mono`}
            />
          </label>
          <p className="text-xs text-slate-500 dark:text-slate-400">
            {roster === null ? t('common.loading') : t('prizeEvents.form.manualCount', { count: manual.entries.length })}
          </p>
          {manualProblems.map((problem) => (
            <p key={problem} className="text-xs text-rose-600 dark:text-rose-300">{problem}</p>
          ))}
        </div>
      )}
      {editing && (
        <p className="text-xs text-slate-500 dark:text-slate-400 sm:col-span-full">{t('prizeEvents.form.editNote')}</p>
      )}
    </form>
  )
}
