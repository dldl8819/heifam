'use client'

import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { useAdminAuth } from '@/lib/admin-auth'
import { apiClient } from '@/lib/api'
import { BalanceModeSwitch } from '@/components/balance-mode-switch'
import { BalanceSeriesBoard } from '@/components/balance-series-board'
import { OwnBalanceSeries } from '@/components/own-balance-series'
import { TierParticipantBoard } from '@/components/tier-participant-board'
import { Alert, AlertContent, AlertDescription, AlertIcon, AlertTitle } from '@/components/ui/alert'
import {
  buildSeriesLineups,
  isOwnSeries,
  orderBoardSeries,
  seriesStartBlock,
  startedSeriesByMatch,
  type SeriesStartBlock,
  type StartedSeries,
} from '@/lib/balance-series'
import { copyTextWithFallback } from '@/lib/clipboard'
import { formatMultiBalanceChatText } from '@/lib/multi-balance-chat'
import { formatPercent } from '@/lib/percent'
import { t } from '@/lib/i18n'
import { useMmrVisibility } from '@/lib/mmr-visibility'
import { recallPageState, rememberPageState } from '@/lib/page-memory'
import { revealBelowSiteHeader } from '@/lib/reveal-below-header'
import { buildMultiBalanceRequestPayload, DEFAULT_MULTI_BALANCE_MODE } from '@/lib/multi-balance-mode'
import { useParticipantSelection } from '@/lib/use-participant-selection'
import type { BalancePlayerInput, BalanceSeries, MultiBalanceMatch, MultiBalanceResponse } from '@/types/api'

const TEMP_GROUP_ID = 1
const MINIMUM_SELECTION_SLOTS = 4
const TEAM_CARD_THEMES = [
  {
    card: 'border-emerald-200 dark:border-emerald-800',
    header: 'border-emerald-200 bg-emerald-50 dark:border-emerald-800 dark:bg-emerald-950/40',
    label: 'text-emerald-700 dark:text-emerald-300',
    metric: 'border-emerald-100 bg-emerald-50/70 dark:border-emerald-900 dark:bg-emerald-950/30',
    player: 'border-emerald-100 bg-emerald-50 text-slate-900 dark:border-emerald-900 dark:bg-emerald-950/40 dark:text-slate-100',
  },
  {
    card: 'border-amber-200 dark:border-amber-800',
    header: 'border-amber-200 bg-amber-50 dark:border-amber-800 dark:bg-amber-950/40',
    label: 'text-amber-700 dark:text-amber-300',
    metric: 'border-amber-100 bg-amber-50/70 dark:border-amber-900 dark:bg-amber-950/30',
    player: 'border-amber-100 bg-amber-50 text-slate-900 dark:border-amber-900 dark:bg-amber-950/40 dark:text-slate-100',
  },
  {
    card: 'border-rose-200 dark:border-rose-800',
    header: 'border-rose-200 bg-rose-50 dark:border-rose-800 dark:bg-rose-950/40',
    label: 'text-rose-700 dark:text-rose-300',
    metric: 'border-rose-100 bg-rose-50/70 dark:border-rose-900 dark:bg-rose-950/30',
    player: 'border-rose-100 bg-rose-50 text-slate-900 dark:border-rose-900 dark:bg-rose-950/40 dark:text-slate-100',
  },
  {
    card: 'border-teal-200 dark:border-teal-800',
    header: 'border-teal-200 bg-teal-50 dark:border-teal-800 dark:bg-teal-950/40',
    label: 'text-teal-700 dark:text-teal-300',
    metric: 'border-teal-100 bg-teal-50/70 dark:border-teal-900 dark:bg-teal-950/30',
    player: 'border-teal-100 bg-teal-50 text-slate-900 dark:border-teal-900 dark:bg-teal-950/40 dark:text-slate-100',
  },
]

type MultiBalanceDisplayTeam = {
  key: string
  teamNumber: number
  players: BalancePlayerInput[]
  totalMmr?: number
}

function getTeamCardTheme(teamNumber: number) {
  return TEAM_CARD_THEMES[(teamNumber - 1) % TEAM_CARD_THEMES.length]
}

function buildPlayerLine(player: BalancePlayerInput, showMmr: boolean): string {
  const assignedRaceText = player.assignedRace
    ? ` · ${player.assignedRace}`
    : ''
  if (!showMmr) {
    return `${player.name}${assignedRaceText}`
  }

  return typeof player.mmr === 'number'
    ? `${player.name}${assignedRaceText} (${player.mmr} MMR)`
    : `${player.name}${assignedRaceText}`
}

function buildDisplayTeams(result: MultiBalanceResponse): MultiBalanceDisplayTeam[] {
  return result.matches.flatMap((match, matchIndex) => [
    {
      key: `multi-team-${match.matchNumber}-home`,
      teamNumber: matchIndex * 2 + 1,
      players: match.homeTeam,
      totalMmr: match.homeMmr,
    },
    {
      key: `multi-team-${match.matchNumber}-away`,
      teamNumber: matchIndex * 2 + 2,
      players: match.awayTeam,
      totalMmr: match.awayMmr,
    },
  ])
}

function seriesBlockMessage(block: SeriesStartBlock): string {
  switch (block.reason) {
    case 'missingPlayers':
      return t('balanceSeries.plan.missingPlayers')
    case 'unassigned':
      return t('balanceSeries.plan.unassignedBlocked', { players: block.nicknames.join(', ') })
    case 'unplannable':
      return t('balanceSeries.plan.unavailable', { number: block.matchNumber })
  }
}

const MULTI_BALANCE_MEMORY_KEY = 'balance.multi'
const MULTI_BALANCE_SLOTS_MEMORY_KEY = 'balance.multi.slots'

// What the page holds while the member visits another menu (lib/page-memory: in memory only).
type MultiBalancePageMemory = {
  result: MultiBalanceResponse | null
  startedSeries: Record<number, StartedSeries>
}

export default function MultiBalancePage() {
  const { canViewMmr, nickname } = useAdminAuth()
  const { mmrVisible } = useMmrVisibility()
  const showMmr = canViewMmr && mmrVisible
  // Coming back from another menu, the page picks up where it was left.
  const [recalled] = useState<MultiBalancePageMemory | null>(() =>
    recallPageState<MultiBalancePageMemory>(MULTI_BALANCE_MEMORY_KEY),
  )
  const [submitting, setSubmitting] = useState<boolean>(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [result, setResult] = useState<MultiBalanceResponse | null>(recalled?.result ?? null)
  const balanceMode = DEFAULT_MULTI_BALANCE_MODE
  const [startingSeries, setStartingSeries] = useState<boolean>(false)
  // The series this result was started as, kept so its races are still known once one is over.
  const [rememberedSeries, setRememberedSeries] = useState<Record<number, StartedSeries>>(
    () => recalled?.startedSeries ?? {},
  )
  const [seriesError, setSeriesError] = useState<string | null>(null)
  // Said when starting this result cancelled the reader's own earlier series it took players from.
  const [seriesNotice, setSeriesNotice] = useState<string | null>(null)
  const [seriesRefreshSignal, setSeriesRefreshSignal] = useState<number>(0)
  const [seriesList, setSeriesList] = useState<BalanceSeries[]>([])
  const startedSeries = useMemo(
    () => (result ? startedSeriesByMatch(result.matches, seriesList, rememberedSeries) : {}),
    [result, seriesList, rememberedSeries],
  )
  // For the list the board reads later, which says which series this result is played as.
  const matchesRef = useRef<MultiBalanceMatch[]>(result?.matches ?? [])
  useEffect(() => {
    matchesRef.current = result?.matches ?? []
    rememberPageState<MultiBalancePageMemory>(MULTI_BALANCE_MEMORY_KEY, { result, startedSeries })
  }, [result, startedSeries])
  // What was copied last: the whole result, or one match by its number.
  const [copied, setCopied] = useState<'all' | number | null>(null)
  const [copyFailed, setCopyFailed] = useState<boolean>(false)
  const resultRef = useRef<HTMLElement>(null)
  // Set when 팀 편성 생성 gets its result, so only a new result is scrolled to, not one recalled.
  const revealResultRef = useRef<boolean>(false)
  const clearResult = () => {
    setSubmitError(null)
    setResult(null)
    setCopied(null)
    setCopyFailed(false)
    setRememberedSeries({})
    setSeriesError(null)
    setSeriesNotice(null)
  }
  const {
    players,
    playersLoading,
    playersError,
    participantSlots,
    participantInputRefs,
    selectedIds,
    resetSelection,
    handleSlotInputChange,
    handleSlotAutocomplete,
  } = useParticipantSelection({
    groupId: TEMP_GROUP_ID,
    showMmr,
    minimumSlots: MINIMUM_SELECTION_SLOTS,
    onSelectionChange: clearResult,
    memoryKey: MULTI_BALANCE_SLOTS_MEMORY_KEY,
  })

  const canSubmit = selectedIds.length >= 4 && !submitting && !startingSeries && !playersLoading

  const validationMessage =
    selectedIds.length === 0
      ? t('multiBalance.validation.selectPlayers')
      : selectedIds.length < 4
        ? t('multiBalance.validation.minimumFour')
        : null
  const displayTeams = useMemo(() => (result ? buildDisplayTeams(result) : []), [result])
  // A list asked for just before a cancel may still come in after it, with the series running.
  const cancelledIdsRef = useRef<Set<number>>(new Set())
  const handleSeriesListChange = useCallback((nextSeries: BalanceSeries[]) => {
    const current = nextSeries.filter((series) => !cancelledIdsRef.current.has(series.seriesId))
    setSeriesList(current)
    setRememberedSeries((previous) => startedSeriesByMatch(matchesRef.current, current, previous))
  }, [])
  const refreshSeries = () => setSeriesRefreshSignal((previous) => previous + 1)
  const handleSeriesCancelled = (seriesId: number) => {
    cancelledIdsRef.current.add(seriesId)
    setSeriesList((previous) => previous.filter((series) => series.seriesId !== seriesId))
    setRememberedSeries(
      Object.fromEntries(Object.entries(startedSeries).filter(([, started]) => started.seriesId !== seriesId)),
    )
    setSeriesError(null)
    setSeriesNotice(null)
    refreshSeries()
  }
  const ownRunningSeries = seriesList.filter(
    (series) => series.status === 'IN_PROGRESS' && isOwnSeries(series, nickname),
  )
  // The races copied with a result are the ones its series plays, as they are now.
  const copiedCompositions = Object.fromEntries(
    Object.entries(startedSeries).map(([matchNumber, started]) => [matchNumber, started.compositions]),
  )

  const handleResetSelection = () => {
    resetSelection()
    clearResult()
  }

  const handleGenerateMultiBalance = async () => {
    clearResult()

    if (selectedIds.length < 4) {
      setSubmitError(t('multiBalance.validation.minimumFour'))
      return
    }

    setSubmitting(true)
    try {
      const response = await apiClient.balanceMatchMulti(
        // Each match plays a series whose games set the races, so no single composition is asked for.
        buildMultiBalanceRequestPayload(TEMP_GROUP_ID, selectedIds, balanceMode, null)
      )
      revealResultRef.current = true
      setResult(response)
      await startSeries(response)
    } catch (error) {
      if (error instanceof Error && error.message.trim().length > 0) {
        setSubmitError(`${t('multiBalance.generateError')} (${error.message})`)
      } else {
        setSubmitError(t('multiBalance.generateError'))
      }
    } finally {
      setSubmitting(false)
    }
  }

  useEffect(() => {
    if (!result || !revealResultRef.current || !resultRef.current) {
      return
    }
    revealResultRef.current = false
    revealBelowSiteHeader(resultRef.current)
  }, [result])

  useEffect(() => {
    if (copied === null) {
      return
    }
    const timeoutId = window.setTimeout(() => setCopied(null), 2000)
    return () => window.clearTimeout(timeoutId)
  }, [copied])

  const handleCopy = async (target: 'all' | number, text: string) => {
    try {
      await copyTextWithFallback(text)
      setCopied(target)
      setCopyFailed(false)
    } catch {
      setCopied(null)
      setCopyFailed(true)
    }
  }

  // A result starts as series as soon as it is made; what keeps it from starting is said above the
  // teams, with a button to try again (a tier set meanwhile, an earlier series cancelled). The
  // reader's own series without a result that share a player with it are cancelled by the start,
  // as a lineup made again replaces the one it was made over.
  const startSeries = async (nextResult: MultiBalanceResponse): Promise<void> => {
    if (nextResult.matches.length === 0) {
      return
    }
    const block = seriesStartBlock(nextResult.matches, players)
    const lineups = buildSeriesLineups(nextResult.matches)
    if (block || !lineups) {
      setSeriesError(seriesBlockMessage(block ?? { reason: 'missingPlayers' }))
      return
    }
    setStartingSeries(true)
    setSeriesError(null)
    setSeriesNotice(null)
    try {
      const response = await apiClient.startBalanceSeries(TEMP_GROUP_ID, lineups)
      const replacedIds = response.replacedSeriesIds ?? []
      replacedIds.forEach((seriesId) => cancelledIdsRef.current.add(seriesId))
      setSeriesNotice(
        replacedIds.length > 0 ? t('balanceSeries.plan.replacedNotice', { count: replacedIds.length }) : null,
      )
      setSeriesList(orderBoardSeries(response.series))
      setRememberedSeries(startedSeriesByMatch(nextResult.matches, response.series))
      refreshSeries()
    } catch (error) {
      setSeriesError(
        error instanceof Error && error.message.trim().length > 0
          ? `${t('balanceSeries.plan.startError')} (${error.message})`
          : t('balanceSeries.plan.startError'),
      )
    } finally {
      setStartingSeries(false)
    }
  }
  const canStartSeries =
    result !== null &&
    result.matches.length > 0 &&
    !submitting &&
    !startingSeries &&
    Object.keys(startedSeries).length === 0

  return (
    <section className="space-y-6">
      <BalanceModeSwitch current="multi" />

      {playersError && (
        <Alert variant="destructive" appearance="light">
          <AlertIcon icon="destructive">!</AlertIcon>
          <AlertContent>
            <AlertTitle>{t('common.errorPrefix')}</AlertTitle>
            <AlertDescription>{playersError}</AlertDescription>
          </AlertContent>
        </Alert>
      )}

      <div className="grid gap-4">
        {/* min-w-0: many players in one tier scroll inside the board instead of widening the page. */}
        <div className="min-w-0">
          <TierParticipantBoard
            title={t('multiBalance.selection.title')}
            helper={t('multiBalance.selection.helper')}
            players={players}
            slots={participantSlots}
            showMmr={showMmr}
            loading={playersLoading}
            selectedCountLabel={t('multiBalance.summary.selectedCount', { count: selectedIds.length })}
            emptyMessage={t('multiBalance.selection.empty')}
            duplicateMessage={t('balance.validation.duplicate')}
            resetLabel={t('multiBalance.selection.reset')}
            action={(
              <button
                type="button"
                onClick={handleGenerateMultiBalance}
                disabled={!canSubmit}
                className="rounded-lg bg-slate-900 px-3 py-1.5 text-xs font-medium text-white transition-colors hover:bg-slate-800 disabled:cursor-not-allowed disabled:bg-slate-300 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white dark:disabled:bg-slate-700 dark:disabled:text-slate-400"
              >
                {submitting ? t('multiBalance.summary.submitting') : t('multiBalance.summary.submit')}
              </button>
            )}
            inputRefs={participantInputRefs}
            onReset={handleResetSelection}
            onSlotInputChange={handleSlotInputChange}
            onSlotAutocomplete={handleSlotAutocomplete}
          />
          {validationMessage && (
            <p className="mt-3 text-xs text-amber-700 dark:text-amber-300">{validationMessage}</p>
          )}
          {submitError && (
            <Alert variant="destructive" appearance="light" size="sm" className="mt-2">
              <AlertIcon icon="destructive">!</AlertIcon>
              <AlertContent>
                <AlertDescription>{submitError}</AlertDescription>
              </AlertContent>
            </Alert>
          )}
        </div>
      </div>

      {result && (
        <section ref={resultRef} tabIndex={-1} className="space-y-4 outline-hidden">
          <div className="flex flex-wrap items-center justify-end gap-2">
            {copyFailed && <p role="alert" className="text-xs text-rose-700 dark:text-rose-300">{t('balance.copy.failed')}</p>}
            <button
              type="button"
              onClick={() => void handleCopy('all', formatMultiBalanceChatText(result, copiedCompositions))}
              aria-label={t('multiBalance.copy.allAriaLabel')}
              className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white"
            >
              {copied === 'all' ? t('balance.copy.copiedButton') : t('multiBalance.copy.allButton')}
            </button>
          </div>
          <header className="overflow-hidden rounded-lg border border-slate-200 bg-white shadow-xs dark:border-slate-700 dark:bg-slate-900">
            <div className="border-b border-slate-200 px-4 py-3 dark:border-slate-700">
              <p className="text-xs font-semibold text-emerald-700 dark:text-emerald-300">{t('multiBalance.result.title')}</p>
              <h3 className="mt-1 text-lg font-semibold text-slate-950 dark:text-slate-100">
                {t('multiBalance.result.summary', {
                  totalPlayers: result.totalPlayers,
                  teamCount: displayTeams.length,
                })}
              </h3>
            </div>
            <div className="grid divide-y divide-slate-200 bg-slate-50 dark:divide-slate-700 dark:bg-slate-800 sm:grid-cols-3 sm:divide-x sm:divide-y-0">
              <div className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                <p>{t('multiBalance.result.teamCount')}</p>
                <p className="mt-1 text-lg font-semibold text-slate-950 dark:text-slate-100">{displayTeams.length}</p>
              </div>
              <div className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                <p>{t('multiBalance.result.assignedPlayers')}</p>
                <p className="mt-1 text-lg font-semibold text-slate-950 dark:text-slate-100">{result.assignedPlayers}</p>
              </div>
              <div className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                <p>{t('multiBalance.result.waitingPlayers')}</p>
                <p className="mt-1 text-lg font-semibold text-slate-950 dark:text-slate-100">{result.waitingPlayers.length}</p>
              </div>
            </div>
          </header>

          {(startingSeries || seriesError || seriesNotice || canStartSeries) && (
            <div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-indigo-200 bg-white px-4 py-3 shadow-xs dark:border-indigo-800 dark:bg-slate-900">
              {startingSeries ? (
                <p role="status" className="text-sm text-slate-700 dark:text-slate-200">{t('balanceSeries.plan.startingSeries')}</p>
              ) : seriesError ? (
                <p role="alert" className="text-sm text-rose-700 dark:text-rose-300">{seriesError}</p>
              ) : seriesNotice ? (
                <p role="status" className="text-sm text-slate-700 dark:text-slate-200">{seriesNotice}</p>
              ) : (
                <p className="text-sm text-slate-700 dark:text-slate-200">{t('balanceSeries.plan.notStarted')}</p>
              )}
              {canStartSeries && (
                <button
                  type="button"
                  onClick={() => void startSeries(result)}
                  className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white"
                >
                  {t('balanceSeries.plan.startButton')}
                </button>
              )}
            </div>
          )}

          {result.waitingPlayers.length > 0 && (
            <article className="rounded-lg border border-amber-200 bg-white p-4 shadow-xs dark:border-amber-800 dark:bg-slate-900">
              <h4 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('multiBalance.result.waitingTitle')}</h4>
              <ul className="mt-3 flex flex-wrap gap-2">
                {result.waitingPlayers.map((player) => (
                  <li
                    key={`waiting-${player.id}`}
                    className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-1.5 text-xs font-medium text-amber-900 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200"
                  >
                    {player.nickname}
                  </li>
                ))}
              </ul>
            </article>
          )}

          <div className="grid gap-4 md:grid-cols-2">
            {displayTeams.map((team) => {
              const theme = getTeamCardTheme(team.teamNumber)

              return (
                <article
                  key={team.key}
                className={`overflow-hidden rounded-lg border bg-white shadow-xs dark:bg-slate-900 ${theme.card}`}
                >
                  <header className={`border-b px-4 py-3 ${theme.header}`}>
                    <div>
                      <p className={`text-xs font-semibold ${theme.label}`}>
                        {t('multiBalance.result.teamLabel', { number: team.teamNumber })}
                      </p>
                    <h4 className="mt-1 text-base font-semibold text-slate-950 dark:text-slate-100">
                        {t('multiBalance.result.teamMemberCount', { count: team.players.length })}
                      </h4>
                    </div>
                  </header>

                  {showMmr && (
                  <div className={`border-b px-4 py-2 text-xs text-slate-700 dark:text-slate-300 ${theme.metric}`}>
                      {t('multiBalance.result.teamTotalMmr')}:{' '}
                      <span className="font-semibold text-slate-950 dark:text-slate-100">
                        {typeof team.totalMmr === 'number' ? team.totalMmr : '-'}
                      </span>
                    </div>
                  )}

                  <ul className="space-y-2 p-4">
                    {team.players.map((player) => (
                      <li
                        key={`${team.key}-${player.name}`}
                        className={`rounded-md border px-3 py-2 text-sm font-medium ${theme.player}`}
                      >
                        {buildPlayerLine(player, showMmr)}
                      </li>
                    ))}
                  </ul>
                </article>
              )
            })}
          </div>

        </section>
      )}

      {/* Kept in one place whether or not a result is shown: the series may have been started on another screen. */}
      <OwnBalanceSeries
        groupId={TEMP_GROUP_ID}
        seriesList={ownRunningSeries}
        onChanged={refreshSeries}
        onCancelled={handleSeriesCancelled}
      />

      {result && (
        <section className="space-y-3">
          <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('multiBalance.result.metricsTitle')}</h3>
          <div className="grid gap-3 md:grid-cols-2">
            {result.matches.map((match, matchIndex) => (
              <article
                key={`balance-metrics-${match.matchNumber}`}
                className="rounded-lg border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900"
              >
                <p className="text-xs font-semibold text-slate-500 dark:text-slate-400">
                  {t('multiBalance.result.matchMetrics', { number: matchIndex + 1 })}
                </p>
                <p className="mt-2 text-sm text-slate-700 dark:text-slate-200">
                  {t('multiBalance.result.expectedWinRate', { team: matchIndex * 2 + 1 })}:{' '}
                  <span className="font-semibold text-slate-950 dark:text-slate-100">
                    {typeof match.expectedHomeWinRate === 'number' ? formatPercent(match.expectedHomeWinRate) : '-'}
                  </span>
                </p>
                {showMmr && typeof match.mmrDiff === 'number' && (
                  <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
                    {t('multiBalance.result.mmrDifference')}: {match.mmrDiff}
                  </p>
                )}
              </article>
            ))}
          </div>
        </section>
      )}

      <BalanceSeriesBoard
        groupId={TEMP_GROUP_ID}
        refreshSignal={seriesRefreshSignal}
        onSeriesListChange={handleSeriesListChange}
        onSeriesCancelled={handleSeriesCancelled}
      />
    </section>
  )
}
