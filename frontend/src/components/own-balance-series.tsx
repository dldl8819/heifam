'use client'

import { useState } from 'react'
import { BalanceSeriesGameEditor } from '@/components/balance-series-game-editor'
import { useAdminAuth } from '@/lib/admin-auth'
import { apiClient } from '@/lib/api'
import { seriesTeamNumber, teamLine } from '@/lib/balance-series'
import { copyTextWithFallback } from '@/lib/clipboard'
import { t } from '@/lib/i18n'
import { formatBalanceSeriesChatText } from '@/lib/multi-balance-chat'
import type { BalanceSeries } from '@/types/api'

type OwnBalanceSeriesProps = {
  groupId: number
  // The running series the reader plays in or is to enter the next result of.
  seriesList: BalanceSeries[]
  onChanged: () => void
  onCancelled: (seriesId: number) => void
}

const SECONDARY_BUTTON_CLASS =
  'rounded-lg border border-slate-300 px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-600 dark:text-slate-200 dark:hover:bg-slate-800'

function OwnSeriesCard({
  groupId,
  series,
  onChanged,
  onCancelled,
}: Omit<OwnBalanceSeriesProps, 'seriesList'> & { series: BalanceSeries }) {
  const { isAdmin } = useAdminAuth()
  const [copied, setCopied] = useState(false)
  const [cancelling, setCancelling] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const nextGame = series.games.find((game) => game.status === 'NEXT')

  const handleCopy = async () => {
    try {
      await copyTextWithFallback(formatBalanceSeriesChatText(series))
      setCopied(true)
      setError(null)
    } catch {
      setCopied(false)
      setError(t('balance.copy.failed'))
    }
  }

  const handleCancel = async () => {
    if (!window.confirm(t('balanceSeries.board.cancelConfirm'))) {
      return
    }
    setCancelling(true)
    setError(null)
    try {
      await apiClient.cancelBalanceSeries(groupId, series.seriesId)
      onCancelled(series.seriesId)
    } catch (cancelError) {
      const detail = cancelError instanceof Error ? cancelError.message.trim() : ''
      setError(detail ? `${t('balanceSeries.board.cancelError')} (${detail})` : t('balanceSeries.board.cancelError'))
      onChanged()
    } finally {
      setCancelling(false)
    }
  }

  return (
    <article className="rounded-lg border border-indigo-200 bg-white p-4 shadow-xs dark:border-indigo-800 dark:bg-slate-900">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <p className="text-xs font-semibold text-indigo-700 dark:text-indigo-300">
          {t('balanceSeries.board.matchLabel', { number: series.matchNumber ?? series.seriesId })} · {series.homeWins} : {series.awayWins}
        </p>
        <div className="flex flex-wrap gap-1">
          <button type="button" onClick={() => void handleCopy()} className={SECONDARY_BUTTON_CLASS}>
            {copied ? t('balance.copy.copiedButton') : t('balance.copy.button')}
          </button>
          {(isAdmin || series.canCancelAsStarter) && (
            <button type="button" onClick={() => void handleCancel()} disabled={cancelling} className={SECONDARY_BUTTON_CLASS}>
              {cancelling ? t('balanceSeries.board.cancelling') : t('balanceSeries.board.cancelButton')}
            </button>
          )}
        </div>
      </div>
      <p className="mt-1 text-xs text-slate-600 dark:text-slate-300">
        {t('balanceSeries.board.teamLabel', { number: seriesTeamNumber(series, 'HOME') })} {teamLine(series.homePlayers)} vs{' '}
        {t('balanceSeries.board.teamLabel', { number: seriesTeamNumber(series, 'AWAY') })} {teamLine(series.awayPlayers)}
      </p>
      <p className="mt-1 text-xs text-slate-600 dark:text-slate-300">
        {series.games
          .map((game) => `${t('teamTournament.games.label', { number: game.gameNumber })} ${game.raceComposition ?? '-'}`)
          .join(' · ')}
      </p>
      {error && <p role="alert" className="mt-2 text-xs text-rose-600 dark:text-rose-300">{error}</p>}
      {nextGame && (
        <div className="mt-3">
          <BalanceSeriesGameEditor key={nextGame.matchId ?? nextGame.gameNumber} series={series} game={nextGame} onChanged={onChanged} />
        </div>
      )}
    </article>
  )
}

/** The reader's own running series with the game to enter next. It shows whether or not this page made the teams. */
export function OwnBalanceSeries({ seriesList, ...actions }: OwnBalanceSeriesProps) {
  if (seriesList.length === 0) {
    return null
  }
  return (
    <section className="space-y-3">
      <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('balanceSeries.board.myInputTitle')}</h3>
      <div className="grid gap-3 md:grid-cols-2">
        {seriesList.map((series) => (
          <OwnSeriesCard key={series.seriesId} series={series} {...actions} />
        ))}
      </div>
    </section>
  )
}
