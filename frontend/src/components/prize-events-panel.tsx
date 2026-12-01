'use client'

import { useCallback, useEffect, useState } from 'react'
import { apiClient } from '@/lib/api'
import { PrizeEventForm } from '@/components/prize-event-form'
import { PrizeResultForm } from '@/components/prize-result-form'
import { LoadingIndicator } from '@/components/ui/loading-indicator'
import { t } from '@/lib/i18n'
import {
  buildPrizeWinners,
  EMPTY_PRIZE_EVENT_FORM,
  initialPrizeDrafts,
  prizeCandidateKey,
  prizeEventFormValues,
  prizeEventMetric,
  type PrizeDraft,
  type PrizeEventFormValues,
} from '@/lib/prize-events'
import type { PrizeEvent, PrizeEventCreateRequest, PrizeEventResultUpdateRequest } from '@/types/api'

type PrizeEventsPanelProps = {
  groupId: number
  // Admins start an event, as they post a notice.
  canCreate: boolean
  // Super admins edit an event, pick its winners and confirm or cancel it (confirming writes the
  // donation ledger), and correct a confirmed one's prizes and amounts.
  canManage: boolean
}

const CARD_CLASS = 'rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900'
const INPUT_CLASS = 'rounded-md border border-slate-300 px-2 py-1 text-sm dark:border-slate-600 dark:bg-slate-900'
const PRIMARY_BUTTON_CLASS =
  'rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-medium text-white hover:bg-slate-800 disabled:cursor-not-allowed disabled:opacity-60 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white'
const SECONDARY_BUTTON_CLASS =
  'rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800'

function describeError(error: unknown, fallback: string): string {
  return error instanceof Error && error.message.trim().length > 0 ? `${fallback} (${error.message})` : fallback
}

// Points earned show as "12p", matches played as "12경기", an entered number with its unit ("427 채팅").
function formatScore(event: PrizeEvent, value: number): string {
  const metric = prizeEventMetric(event)
  const shown = value.toLocaleString('ko-KR')
  if (metric === 'MANUAL') {
    return t('prizeEvents.manualScore', { value: shown, unit: event.unitLabel ?? '' })
  }
  return t(metric === 'GAMES' ? 'prizeEvents.games' : 'prizeEvents.points', { value: shown })
}

// The title of the score column: the points, matches played, or the unit an event's numbers count.
function scoreHeader(event: PrizeEvent): string {
  const metric = prizeEventMetric(event)
  if (metric === 'MANUAL') {
    return event.unitLabel ?? ''
  }
  return t(metric === 'GAMES' ? 'prizeEvents.table.games' : 'prizeEvents.table.points')
}

function metricLabel(event: PrizeEvent): string {
  const metric = prizeEventMetric(event)
  return metric === 'MANUAL'
    ? t('prizeEvents.metricManual', { unit: event.unitLabel ?? '' })
    : t(`prizeEvents.metric.${metric}`)
}

function todayInKorea(): string {
  return new Date(Date.now() + 9 * 60 * 60 * 1000).toISOString().slice(0, 10)
}

export function PrizeEventsPanel({ groupId, canCreate, canManage }: PrizeEventsPanelProps) {
  const [events, setEvents] = useState<PrizeEvent[]>([])
  const [loading, setLoading] = useState<boolean>(true)
  const [error, setError] = useState<string | null>(null)
  const [message, setMessage] = useState<string | null>(null)
  const [busy, setBusy] = useState<boolean>(false)
  // The event a super admin is editing, with what its form starts from.
  const [editing, setEditing] = useState<{ eventId: number; values: PrizeEventFormValues } | null>(null)
  // The confirmed event whose prizes and amounts a super admin is correcting.
  const [correctingId, setCorrectingId] = useState<number | null>(null)
  const [drafts, setDrafts] = useState<Record<number, Record<string, PrizeDraft>>>({})
  const [paidOn, setPaidOn] = useState<Record<number, string>>({})

  const load = useCallback(async () => {
    try {
      const response = await apiClient.getPrizeEvents(groupId)
      setEvents(response.events)
      setDrafts((previous) => {
        const next = { ...previous }
        response.events.forEach((event) => {
          if (event.status === 'OPEN' && !next[event.eventId]) {
            next[event.eventId] = initialPrizeDrafts(event.candidates, event.winnerCount)
          }
        })
        return next
      })
      setError(null)
    } catch {
      setError(t('prizeEvents.loadError'))
    } finally {
      setLoading(false)
    }
  }, [groupId])

  useEffect(() => {
    void load()
  }, [load])

  const handleCreate = async (payload: PrizeEventCreateRequest): Promise<boolean> => {
    setBusy(true)
    setMessage(null)
    try {
      await apiClient.createPrizeEvent(groupId, payload)
      await load()
      return true
    } catch (createError) {
      setError(describeError(createError, t('prizeEvents.saveError')))
      return false
    } finally {
      setBusy(false)
    }
  }

  // A MANUAL event's numbers are read first, so its form starts with them as they were pasted.
  const startEdit = async (event: PrizeEvent) => {
    setMessage(null)
    setError(null)
    setEditing(null)
    setCorrectingId(null)
    if (event.status === 'CONFIRMED') {
      setCorrectingId(event.eventId)
      return
    }
    if (prizeEventMetric(event) !== 'MANUAL') {
      setEditing({ eventId: event.eventId, values: prizeEventFormValues(event, []) })
      return
    }
    setBusy(true)
    try {
      const response = await apiClient.getPrizeEventEntries(groupId, event.eventId)
      setEditing({ eventId: event.eventId, values: prizeEventFormValues(event, response.entries) })
    } catch (entriesError) {
      setError(describeError(entriesError, t('prizeEvents.editLoadError')))
    } finally {
      setBusy(false)
    }
  }

  const handleUpdate = async (eventId: number, payload: PrizeEventCreateRequest): Promise<boolean> => {
    setBusy(true)
    setMessage(null)
    try {
      await apiClient.updatePrizeEvent(groupId, eventId, payload)
      // The candidates may differ now; the picks start again from them.
      setDrafts((previous) => {
        const next = { ...previous }
        delete next[eventId]
        return next
      })
      setEditing(null)
      setMessage(t('prizeEvents.updated', { title: payload.title }))
      await load()
      return true
    } catch (updateError) {
      setError(describeError(updateError, t('prizeEvents.saveError')))
      return false
    } finally {
      setBusy(false)
    }
  }

  const handleCorrect = async (eventId: number, payload: PrizeEventResultUpdateRequest): Promise<boolean> => {
    setBusy(true)
    setMessage(null)
    try {
      await apiClient.updatePrizeEventResult(groupId, eventId, payload)
      setCorrectingId(null)
      setMessage(t('prizeEvents.updated', { title: payload.title }))
      await load()
      return true
    } catch (correctError) {
      setError(describeError(correctError, t('prizeEvents.saveError')))
      return false
    } finally {
      setBusy(false)
    }
  }

  const updateDraft = (eventId: number, candidateKey: string, change: Partial<PrizeDraft>) => {
    setDrafts((previous) => ({
      ...previous,
      [eventId]: {
        ...previous[eventId],
        [candidateKey]: { ...(previous[eventId]?.[candidateKey] ?? { selected: false, prize: '', amount: '' }), ...change },
      },
    }))
  }

  const handleConfirm = async (event: PrizeEvent) => {
    const winners = buildPrizeWinners(event.candidates, drafts[event.eventId] ?? {})
    if (winners === null) {
      setError(t('prizeEvents.amountInvalid'))
      return
    }
    if (winners.length === 0) {
      setError(t('prizeEvents.pickWinners'))
      return
    }
    const total = winners.reduce((sum, winner) => sum + winner.amount, 0)
    if (!window.confirm(t('prizeEvents.confirmPrompt', { count: winners.length, total: total.toLocaleString('ko-KR') }))) {
      return
    }
    setBusy(true)
    setMessage(null)
    try {
      await apiClient.confirmPrizeEvent(groupId, event.eventId, {
        paidOn: paidOn[event.eventId] || todayInKorea(),
        winners,
      })
      setMessage(t('prizeEvents.confirmed', { title: event.title }))
      await load()
    } catch (confirmError) {
      setError(describeError(confirmError, t('prizeEvents.saveError')))
    } finally {
      setBusy(false)
    }
  }

  const handleCancel = async (event: PrizeEvent) => {
    if (!window.confirm(t('prizeEvents.cancelPrompt', { title: event.title }))) {
      return
    }
    setBusy(true)
    try {
      await apiClient.cancelPrizeEvent(groupId, event.eventId)
      await load()
    } catch (cancelError) {
      setError(describeError(cancelError, t('prizeEvents.saveError')))
    } finally {
      setBusy(false)
    }
  }

  const handleDelete = async (event: PrizeEvent) => {
    if (!window.confirm(t('prizeEvents.deletePrompt', { title: event.title }))) {
      return
    }
    setBusy(true)
    try {
      await apiClient.deletePrizeEvent(groupId, event.eventId)
      await load()
    } catch (deleteError) {
      setError(describeError(deleteError, t('prizeEvents.saveError')))
    } finally {
      setBusy(false)
    }
  }

  return (
    <section className={`${CARD_CLASS} space-y-4`}>
      <div className="space-y-1">
        <h2 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('prizeEvents.title')}</h2>
        <p className="text-xs text-slate-500 dark:text-slate-400">{t('prizeEvents.description')}</p>
      </div>

      {error && <p role="alert" className="text-xs text-rose-600 dark:text-rose-300">{error}</p>}
      {message && <p className="text-xs text-emerald-700 dark:text-emerald-300">{message}</p>}

      {canCreate && (
        <PrizeEventForm
          groupId={groupId}
          initialValues={EMPTY_PRIZE_EVENT_FORM}
          submitLabel={t('prizeEvents.form.create')}
          busy={busy}
          onSubmit={handleCreate}
          onError={setError}
        />
      )}

      {loading && <LoadingIndicator label={t('common.loading')} />}
      {!loading && events.length === 0 && <p className="text-sm text-slate-500 dark:text-slate-400">{t('prizeEvents.empty')}</p>}

      <ul className="space-y-3">
        {events.map((event) => {
          return (
          <li key={event.eventId} className="space-y-2 rounded-lg border border-slate-200 p-3 dark:border-slate-700">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <p className="text-sm font-semibold text-slate-900 dark:text-slate-100">{event.title}</p>
                <p className="text-xs text-slate-500 dark:text-slate-400">
                  {t('prizeEvents.period', {
                    start: event.periodStart,
                    end: event.periodEnd,
                    count: event.winnerCount,
                    metric: metricLabel(event),
                  })}
                </p>
              </div>
              <div className="flex items-center gap-2">
                <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[11px] font-medium text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                  {t(`prizeEvents.status.${event.status}`)}
                </span>
                {canManage &&
                  (event.status === 'OPEN' || event.status === 'CONFIRMED') &&
                  editing?.eventId !== event.eventId &&
                  correctingId !== event.eventId && (
                  <button type="button" disabled={busy} onClick={() => void startEdit(event)} className={SECONDARY_BUTTON_CLASS}>
                    {t('prizeEvents.edit')}
                  </button>
                )}
                {canManage && event.status === 'CANCELLED' && (
                  <button type="button" disabled={busy} onClick={() => void handleDelete(event)} className={SECONDARY_BUTTON_CLASS}>
                    {t('prizeEvents.delete')}
                  </button>
                )}
              </div>
            </div>

            {canManage && event.status === 'OPEN' && editing?.eventId === event.eventId && (
              <PrizeEventForm
                groupId={groupId}
                initialValues={editing.values}
                submitLabel={t('prizeEvents.form.save')}
                busy={busy}
                onSubmit={(payload) => handleUpdate(event.eventId, payload)}
                onError={setError}
                onClose={() => setEditing(null)}
                editingTitle={event.title}
              />
            )}

            {event.status === 'OPEN' && editing?.eventId !== event.eventId && (
              <div className="space-y-2">
                {event.candidates.length === 0 ? (
                  <p className="text-xs text-slate-500 dark:text-slate-400">{t('prizeEvents.noCandidates')}</p>
                ) : (
                  <table className="min-w-full text-left text-sm">
                    <thead className="text-xs text-slate-500 dark:text-slate-400">
                      <tr>
                        {canManage && <th className="py-1 pr-2">{t('prizeEvents.table.pick')}</th>}
                        <th className="py-1 pr-2">{t('prizeEvents.table.rank')}</th>
                        <th className="py-1 pr-2">{t('prizeEvents.table.nickname')}</th>
                        <th className="py-1 pr-2">{scoreHeader(event)}</th>
                        {canManage && <th className="py-1 pr-2">{t('prizeEvents.table.prize')}</th>}
                        {canManage && <th className="py-1 pr-2">{t('prizeEvents.table.amount')}</th>}
                      </tr>
                    </thead>
                    <tbody>
                      {event.candidates.map((candidate) => {
                        const candidateKey = prizeCandidateKey(candidate)
                        const draft = drafts[event.eventId]?.[candidateKey]
                        return (
                          <tr key={candidateKey} className="border-t border-slate-100 dark:border-slate-800">
                            {canManage && (
                              <td className="py-1 pr-2">
                                <input
                                  type="checkbox"
                                  checked={draft?.selected ?? false}
                                  onChange={(change) => updateDraft(event.eventId, candidateKey, { selected: change.target.checked })}
                                  aria-label={t('prizeEvents.table.pick')}
                                />
                              </td>
                            )}
                            <td className="py-1 pr-2 font-medium">{candidate.rank}</td>
                            <td className="py-1 pr-2">{candidate.nickname ?? t('prizeEvents.unknownNickname')}</td>
                            <td className="py-1 pr-2">{formatScore(event, candidate.points)}</td>
                            {canManage && (
                              <td className="py-1 pr-2">
                                <input
                                  value={draft?.prize ?? ''}
                                  aria-label={t('a11y.fields.ofRow', { row: candidate.nickname ?? t('prizeEvents.unknownNickname'), field: t('prizeEvents.table.prize') })}
                                  maxLength={100}
                                  onChange={(change) => updateDraft(event.eventId, candidateKey, { prize: change.target.value })}
                                  placeholder={t('prizeEvents.table.prizePlaceholder')}
                                  className={`${INPUT_CLASS} w-36`}
                                />
                              </td>
                            )}
                            {canManage && (
                              <td className="py-1 pr-2">
                                <input
                                  inputMode="numeric"
                                  value={draft?.amount ?? ''}
                                  aria-label={t('a11y.fields.ofRow', { row: candidate.nickname ?? t('prizeEvents.unknownNickname'), field: t('prizeEvents.table.amount') })}
                                  onChange={(change) => updateDraft(event.eventId, candidateKey, { amount: change.target.value })}
                                  placeholder="0"
                                  className={`${INPUT_CLASS} w-24`}
                                />
                              </td>
                            )}
                          </tr>
                        )
                      })}
                    </tbody>
                  </table>
                )}
                {canManage && (
                  <div className="flex flex-wrap items-center gap-2">
                    <label className="flex items-center gap-1 text-xs text-slate-600 dark:text-slate-300">
                      {t('prizeEvents.paidOn')}
                      <input
                        type="date"
                        value={paidOn[event.eventId] ?? ''}
                        onChange={(change) => setPaidOn((previous) => ({ ...previous, [event.eventId]: change.target.value }))}
                        className={INPUT_CLASS}
                      />
                    </label>
                    <button type="button" disabled={busy || event.candidates.length === 0} onClick={() => void handleConfirm(event)} className={PRIMARY_BUTTON_CLASS}>
                      {t('prizeEvents.confirm')}
                    </button>
                    <button type="button" disabled={busy} onClick={() => void handleCancel(event)} className={SECONDARY_BUTTON_CLASS}>
                      {t('prizeEvents.cancel')}
                    </button>
                  </div>
                )}
              </div>
            )}

            {canManage && event.status === 'CONFIRMED' && correctingId === event.eventId && (
              <PrizeResultForm
                event={event}
                busy={busy}
                formatScore={(value) => formatScore(event, value)}
                onSubmit={(payload) => handleCorrect(event.eventId, payload)}
                onError={setError}
                onClose={() => setCorrectingId(null)}
              />
            )}

            {event.status === 'CONFIRMED' && correctingId !== event.eventId && (
              <ol className="space-y-1 text-sm">
                {event.winners.map((winner) => (
                  <li key={winner.place} className="flex flex-wrap items-baseline gap-2">
                    <span className="font-semibold text-slate-900 dark:text-slate-100">{t('prizeEvents.place', { place: winner.place })}</span>
                    <span className="text-slate-800 dark:text-slate-200">{winner.nickname ?? t('prizeEvents.leftMember')}</span>
                    <span className="text-xs text-slate-500 dark:text-slate-400">{formatScore(event, winner.points)}</span>
                    {winner.prize && <span className="text-xs text-slate-700 dark:text-slate-300">{winner.prize}</span>}
                    {winner.amount > 0 && (
                      <span className="text-xs text-slate-500 dark:text-slate-400">
                        {t('prizeEvents.amount', { amount: winner.amount.toLocaleString('ko-KR') })}
                        {winner.ledgerLinked && ` · ${t('prizeEvents.ledgerLinked')}`}
                      </span>
                    )}
                  </li>
                ))}
              </ol>
            )}
          </li>
          )
        })}
      </ul>
    </section>
  )
}
