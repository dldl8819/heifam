import { formatPercent } from '@/lib/percent'
import type { BalancePlayerInput, BalanceSeries, MultiBalanceMatch, MultiBalanceResponse } from '@/types/api'

function formatPlayerForChat(player: BalancePlayerInput): string {
  return `${player.name}${player.assignedRace ? `(${player.assignedRace})` : ''}`
}

/**
 * One match of a multi-balance as a line for the game's chat, like the balance page's copy: the
 * two teams by their numbers on the page (match 2 plays teams 3 and 4) and the first team's
 * expected win rate. Names only: no MMR goes into copied text.
 */
export function formatMultiBalanceMatchChatText(
  match: MultiBalanceMatch,
  matchIndex: number,
  raceCompositions: string[] = [],
): string {
  const homeTeamNumber = matchIndex * 2 + 1
  const awayTeamNumber = homeTeamNumber + 1
  const homeTeam = match.homeTeam.map(formatPlayerForChat).join(', ')
  const awayTeam = match.awayTeam.map(formatPlayerForChat).join(', ')
  const homeWinRate = typeof match.expectedHomeWinRate === 'number' ? formatPercent(match.expectedHomeWinRate) : '-'

  const compositionText = raceCompositions.length > 0 ? ` / ${raceCompositions.join(', ')}` : ''
  return `${homeTeamNumber}팀: ${homeTeam} / ${awayTeamNumber}팀: ${awayTeam} / ${homeTeamNumber}팀 승률 ${homeWinRate}${compositionText}`
}

/** The whole result for a group chat: every match on its own line, then whoever is left waiting. */
export function formatMultiBalanceChatText(
  result: MultiBalanceResponse,
  startedCompositions: Record<number, string[]> = {},
): string {
  const lines = result.matches.map(
    (match, matchIndex) => {
      const plannedCompositions = match.seriesPlan?.games
        ?.map((game) => game.raceComposition)
        .filter((composition): composition is NonNullable<typeof composition> => typeof composition === 'string') ?? []
      const compositions = startedCompositions[match.matchNumber] ?? plannedCompositions
      return `경기${match.matchNumber} ${formatMultiBalanceMatchChatText(match, matchIndex, compositions)}`
    },
  )
  if (result.waitingPlayers.length > 0) {
    lines.push(`대기: ${result.waitingPlayers.map((player) => player.nickname).join(', ')}`)
  }
  return lines.join('\n')
}

/** A completed or running series in the board, suitable for lobby chat. */
export function formatBalanceSeriesChatText(series: BalanceSeries): string {
  const home = series.homePlayers.map((player) => player.nickname ?? '-').join(', ')
  const away = series.awayPlayers.map((player) => player.nickname ?? '-').join(', ')
  const compositions = series.games
    .map((game) => game.raceComposition)
    .filter((composition): composition is NonNullable<typeof composition> => typeof composition === 'string')
  const compositionText = compositions.length > 0 ? ` / ${compositions.join(', ')}` : ''
  return `${seriesTeamNumberForChat(series, 'HOME')}팀: ${home} / ${seriesTeamNumberForChat(series, 'AWAY')}팀: ${away}${compositionText}`
}

function seriesTeamNumberForChat(series: BalanceSeries, side: 'HOME' | 'AWAY'): number {
  return side === 'HOME' ? series.homeTeamNumber ?? 1 : series.awayTeamNumber ?? 2
}
