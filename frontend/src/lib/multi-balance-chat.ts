import { seriesCompositions, seriesTeamNumber } from '@/lib/balance-series'
import type { BalancePlayerInput, BalanceSeries, MultiBalanceMatch, MultiBalanceResponse } from '@/types/api'

function formatPlayerForChat(player: BalancePlayerInput): string {
  return `${player.name}${player.assignedRace ? `(${player.assignedRace})` : ''}`
}

/**
 * One match of a multi-balance as a line for the game's chat, like the balance page's copy: the
 * two teams by their numbers on the page (match 2 plays teams 3 and 4). Names and compositions
 * only: no MMR or expected win rate goes into copied text.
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
  const compositionText = raceCompositions.length > 0 ? ` / ${raceCompositions.join(', ')}` : ''
  return `${homeTeamNumber}팀: ${homeTeam} / ${awayTeamNumber}팀: ${awayTeam}${compositionText}`
}

/**
 * The whole result for a group chat: every match on its own line, then whoever is left waiting.
 * The races are the ones of the series the match is played as, by match number. A match without a
 * series has none yet: they are drawn when it starts.
 */
export function formatMultiBalanceChatText(
  result: MultiBalanceResponse,
  startedCompositions: Record<number, string[]> = {},
): string {
  const lines = result.matches.map(
    (match, matchIndex) =>
      `경기${match.matchNumber} ${formatMultiBalanceMatchChatText(match, matchIndex, startedCompositions[match.matchNumber])}`,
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
  const compositions = seriesCompositions(series)
  const compositionText = compositions.length > 0 ? ` / ${compositions.join(', ')}` : ''
  return `${seriesTeamNumber(series, 'HOME')}팀: ${home} / ${seriesTeamNumber(series, 'AWAY')}팀: ${away}${compositionText}`
}
