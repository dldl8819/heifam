'use client'

import { useState } from 'react'
import { apiClient, isApiConflictError, isApiForbiddenError } from '@/lib/api'
import { SeriesGameView, type GameDraft } from '@/components/series-game-view'
import { buildParticipantRaces, initialRaceDraft, raceDraftMatchesComposition } from '@/lib/team-tournament'
import { seriesTeamNumber } from '@/lib/balance-series'
import { t } from '@/lib/i18n'
import type { BalanceSeries, TeamSide, TournamentGame } from '@/types/api'

type BalanceSeriesGameEditorProps = {
  series: BalanceSeries
  game: TournamentGame
  // The series moved on, by this result or by someone else's: it is to be read again.
  onChanged: () => void
}

function sideLabel(series: BalanceSeries, side: TeamSide): string {
  return t('balanceSeries.board.teamLabel', { number: seriesTeamNumber(series, side) })
}

/** The result form of one game. Give it a key per game: what is filled in belongs to that game only. */
export function BalanceSeriesGameEditor({ series, game, onChanged }: BalanceSeriesGameEditorProps) {
  const [draft, setDraft] = useState<GameDraft>({ winner: '', races: initialRaceDraft(game) })
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)
  const matchId = game.matchId

  const submit = async () => {
    if (matchId === null) return
    if (draft.winner !== 'HOME' && draft.winner !== 'AWAY') {
      setError(t('teamTournament.games.winnerPlaceholder'))
      return
    }
    if (!raceDraftMatchesComposition(game, draft.races)) {
      setError(t('teamTournament.games.racesMismatch', { composition: game.raceComposition ?? '' }))
      return
    }
    const winners = (draft.winner === 'HOME' ? game.homePlayers : game.awayPlayers)
      .map((player) => player.nickname ?? '-')
      .join(', ')
    if (!window.confirm(t('teamTournament.games.confirmWinner', { team: sideLabel(series, draft.winner), players: winners }))) {
      return
    }
    setSubmitting(true)
    setError(null)
    try {
      await apiClient.submitMatchResult(matchId, {
        winnerTeam: draft.winner,
        participantRaces: buildParticipantRaces(game, draft.races),
      })
      onChanged()
    } catch (submitError) {
      if (isApiConflictError(submitError)) {
        setError(t('balanceSeries.board.conflict'))
        onChanged()
      } else if (isApiForbiddenError(submitError)) {
        setError(t('teamTournament.games.forbidden'))
      } else {
        setError(submitError instanceof Error ? submitError.message : t('teamTournament.games.submitError'))
      }
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <SeriesGameView
      game={game}
      homeLabel={sideLabel(series, 'HOME')}
      awayLabel={sideLabel(series, 'AWAY')}
      editable={series.status === 'IN_PROGRESS' && game.status === 'NEXT'}
      draft={draft}
      submitting={submitting}
      error={error ?? undefined}
      onDraftChange={(change) => {
        setDraft((previous) => change(previous))
        setError(null)
      }}
      onSubmit={() => void submit()}
    />
  )
}
