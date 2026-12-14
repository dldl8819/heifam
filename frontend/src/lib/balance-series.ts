import { unassignedNicknames } from '@/lib/unassigned-players'
import type {
  BalancePlayerInput,
  BalancePlayerOption,
  BalanceSeries,
  RaceComposition,
  TeamSide,
  BalanceSeriesLineup,
  MultiBalanceMatch,
  MultiBalanceSeriesGame,
  TournamentPlayer,
  TournamentSeriesFormat,
} from '@/types/api'

export const BALANCE_SERIES_POLL_MS = 15000

const OFF_RACES = ['T', 'Z'] as const
// Random games are drawn among PPP, PPT, PPZ and PTZ, so only 3:3 matches can play them.
const RANDOM_SERIES_TEAM_SIZE = 3

export type OffRaceAssignment = {
  race: (typeof OFF_RACES)[number]
  players: string[]
}

/**
 * One lineup per match of a multi-balance result, with the format it plays (see chosenSeriesFormat;
 * formats are the ones picked, by match number); null when a player has no id to start a series with.
 */
export function buildSeriesLineups(
  matches: MultiBalanceMatch[],
  formats: Record<number, TournamentSeriesFormat> = {},
): BalanceSeriesLineup[] | null {
  const lineups: BalanceSeriesLineup[] = []
  for (const match of matches) {
    const homePlayerIds = match.homeTeam.map((player) => player.playerId)
    const awayPlayerIds = match.awayTeam.map((player) => player.playerId)
    if ([...homePlayerIds, ...awayPlayerIds].some((id) => typeof id !== 'number' || !Number.isFinite(id))) {
      return null
    }
    const format = chosenSeriesFormat(match, formats)
    lineups.push({
      homePlayerIds: homePlayerIds as number[],
      awayPlayerIds: awayPlayerIds as number[],
      ...(format ? { format } : {}),
    })
  }
  return lineups.length > 0 ? lineups : null
}

/** Why the matches of a result cannot be started as series; null when they can. */
export type SeriesStartBlock =
  | { reason: 'missingPlayers' }
  | { reason: 'unassigned'; nicknames: string[] }
  | { reason: 'unplannable'; matchNumber: number }

/**
 * Checked before a result starts as series, so the page says what is in the way: a player without
 * an id, one whose tier is still to be set, or a 2:2 match whose teams share no race composition
 * (a 3:3 one draws its games whatever its players can play).
 */
export function seriesStartBlock(
  matches: MultiBalanceMatch[],
  players: ReadonlyArray<BalancePlayerOption>,
): SeriesStartBlock | null {
  if (!buildSeriesLineups(matches)) {
    return { reason: 'missingPlayers' }
  }
  const nicknames = unassignedNicknames(
    matches.flatMap((match) => [...match.homeTeam, ...match.awayTeam]).map((player) => player.playerId),
    players,
  )
  if (nicknames.length > 0) {
    return { reason: 'unassigned', nicknames }
  }
  const unplannable = matches.find((match) => chosenSeriesFormat(match) === null)
  return unplannable ? { reason: 'unplannable', matchNumber: unplannable.matchNumber } : null
}

/** The series a match of the result is played as, with the races of its games. */
export type StartedSeries = {
  seriesId: number
  compositions: RaceComposition[]
}

export function seriesCompositions(series: BalanceSeries): RaceComposition[] {
  return series.games
    .map((game) => game.raceComposition)
    .filter((composition): composition is RaceComposition => composition !== null)
}

/**
 * Which series each match of the result is played as, by match number. A running series of the same
 * two teams is the match's; match numbers alone say nothing, as every multi-balance of the day
 * counts from 1. One found before is kept once it is over, with its races as they are now.
 */
export function startedSeriesByMatch(
  matches: MultiBalanceMatch[],
  seriesList: BalanceSeries[],
  remembered: Record<number, StartedSeries> = {},
): Record<number, StartedSeries> {
  const started: Record<number, StartedSeries> = {}
  for (const match of matches) {
    const before = remembered[match.matchNumber]
    const series =
      seriesList.find((item) => item.status === 'IN_PROGRESS' && playsMatch(item, match)) ??
      seriesList.find((item) => item.seriesId === before?.seriesId)
    if (series) {
      started[match.matchNumber] = { seriesId: series.seriesId, compositions: seriesCompositions(series) }
    } else if (before) {
      started[match.matchNumber] = before
    }
  }
  return started
}

function playsMatch(series: BalanceSeries, match: MultiBalanceMatch): boolean {
  return (
    samePlayers(series.homePlayers, match.homeTeam) && samePlayers(series.awayPlayers, match.awayTeam)
  )
}

function samePlayers(team: TournamentPlayer[], planned: BalancePlayerInput[]): boolean {
  const ids = new Set(team.map((player) => player.playerId))
  return (
    planned.length > 0 &&
    team.length === planned.length &&
    planned.every((player) => typeof player.playerId === 'number' && ids.has(player.playerId))
  )
}

/** Whether the reader plays in a series or is the one it is waiting on for its next result. */
export function isOwnSeries(series: BalanceSeries, nickname: string | null | undefined): boolean {
  const own = nickname?.trim().toLowerCase() ?? ''
  return (
    own.length > 0 &&
    [series.createdByNickname, ...[...series.homePlayers, ...series.awayPlayers].map((player) => player.nickname)].some(
      (name) => name?.trim().toLowerCase() === own,
    )
  )
}

/**
 * The formats a match may play, the one it starts on first: any 3:3 match may draw its games at
 * random whatever its players can play, teams that could mix may mix or play Protoss best of three,
 * others play Protoss best of three.
 */
export function seriesFormatOptions(match: MultiBalanceMatch): TournamentSeriesFormat[] {
  const options: TournamentSeriesFormat[] =
    match.seriesPlan?.format === 'MIXED_THREE'
      ? ['MIXED_THREE', 'BEST_OF_THREE']
      : match.seriesPlan
        ? ['BEST_OF_THREE']
        : []
  return isRandomSeriesSize(match) ? ['RANDOM_THREE', ...options] : options
}

/** A choice is shown when a match has more than one format to choose from. */
export function canChooseSeriesFormat(match: MultiBalanceMatch): boolean {
  return seriesFormatOptions(match).length > 1
}

/**
 * The format a match plays: the one picked for it if it may play it; else random games for a 3:3
 * match and its plan for a 2:2 one; null for a 2:2 match without a plan.
 */
export function chosenSeriesFormat(
  match: MultiBalanceMatch,
  formats: Record<number, TournamentSeriesFormat> = {},
): TournamentSeriesFormat | null {
  const picked = formats[match.matchNumber]
  if (picked && seriesFormatOptions(match).includes(picked)) {
    return picked
  }
  if (isRandomSeriesSize(match)) {
    return 'RANDOM_THREE'
  }
  return match.seriesPlan?.format ?? null
}

function isRandomSeriesSize(match: MultiBalanceMatch): boolean {
  return match.teamSize === RANDOM_SERIES_TEAM_SIZE
}

/**
 * The games a match would play in the chosen format; the backend plans the Protoss games the same
 * way. Random games are drawn only when the series starts, so there is nothing to show before.
 */
export function previewSeriesGames(match: MultiBalanceMatch, format: TournamentSeriesFormat): MultiBalanceSeriesGame[] {
  const plan = match.seriesPlan
  if (!plan || format === 'RANDOM_THREE') {
    return []
  }
  if (format === plan.format) {
    return plan.games
  }
  const protoss = 'P'.repeat(match.teamSize) as MultiBalanceSeriesGame['raceComposition']
  return [1, 2, 3].map((gameNumber) => ({
    gameNumber,
    raceComposition: protoss,
    homeRaces: match.homeTeam.map(() => 'P' as const),
    awayRaces: match.awayTeam.map(() => 'P' as const),
  }))
}

/** Who takes Terran or Zerg in a planned game, home players first; empty for an all-Protoss game. */
export function offRaceAssignments(
  game: MultiBalanceSeriesGame,
  homeTeam: BalancePlayerInput[],
  awayTeam: BalancePlayerInput[],
): OffRaceAssignment[] {
  return OFF_RACES.flatMap((race) => {
    const players = [
      ...homeTeam.filter((_, index) => game.homeRaces?.[index] === race),
      ...awayTeam.filter((_, index) => game.awayRaces?.[index] === race),
    ].map((player) => player.name)
    return players.length > 0 ? [{ race, players }] : []
  })
}

// Series started by one multi-balance are saved together, moments apart.
const SAME_MULTI_BALANCE_MS = 60_000

/**
 * The series of one multi-balance stay together in match order, so match 1 is left of match 2
 * whichever of them is over. Multi-balances with a series still running come first, then the
 * newest. Series of one multi-balance have rising ids and match numbers and start together.
 */
export function orderBoardSeries(series: BalanceSeries[]): BalanceSeries[] {
  const groups: BalanceSeries[][] = []
  for (const item of [...series].sort((left, right) => left.seriesId - right.seriesId)) {
    const group = groups[groups.length - 1]
    const previous = group?.[group.length - 1]
    const sameMultiBalance =
      previous !== undefined &&
      item.matchNumber !== null &&
      previous.matchNumber !== null &&
      item.matchNumber > previous.matchNumber &&
      Math.abs(Date.parse(item.createdAt) - Date.parse(group[0].createdAt)) <= SAME_MULTI_BALANCE_MS
    if (sameMultiBalance) {
      group.push(item)
    } else {
      groups.push([item])
    }
  }
  const running = (group: BalanceSeries[]) => (group.some((item) => item.status === 'IN_PROGRESS') ? 0 : 1)
  return groups
    .sort((left, right) => running(left) - running(right) || right[0].seriesId - left[0].seriesId)
    .flat()
}

/** The team numbers the multi-balance showed (match n is teams 2n-1 and 2n); 1 and 2 for older series. */
export function seriesTeamNumber(series: BalanceSeries, side: TeamSide): number {
  return side === 'HOME' ? (series.homeTeamNumber ?? 1) : (series.awayTeamNumber ?? 2)
}

export type MatchBalanceMetrics = {
  expectedHomeWinRate: number | null
  mmrDiff: number | null
  averageTeamMmr: number | null
}

/** The balance page's metrics for one multi-balance match; MMR ones are null when MMR is hidden. */
export function matchBalanceMetrics(match: MultiBalanceMatch): MatchBalanceMetrics {
  const bothTotals = typeof match.homeMmr === 'number' && typeof match.awayMmr === 'number'
  return {
    expectedHomeWinRate: typeof match.expectedHomeWinRate === 'number' ? match.expectedHomeWinRate : null,
    mmrDiff: typeof match.mmrDiff === 'number' ? match.mmrDiff : null,
    averageTeamMmr: bothTotals ? Math.round(((match.homeMmr as number) + (match.awayMmr as number)) / 2) : null,
  }
}

export function teamLine(players: TournamentPlayer[]): string {
  return players.map((player) => player.nickname ?? '-').join(', ')
}
