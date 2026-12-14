import { describe, expect, it } from 'vitest'
import {
  buildSeriesLineups,
  canChooseSeriesFormat,
  chosenSeriesFormat,
  isOwnSeries,
  matchBalanceMetrics,
  offRaceAssignments,
  orderBoardSeries,
  previewSeriesGames,
  seriesFormatOptions,
  seriesStartBlock,
  seriesTeamNumber,
  startedSeriesByMatch,
  teamLine,
} from './balance-series'
import type { BalancePlayerOption, BalanceSeries, MultiBalanceMatch, RaceComposition } from '@/types/api'

function match(homeIds: Array<number | undefined>, awayIds: number[]): MultiBalanceMatch {
  return {
    matchNumber: 1,
    matchType: '3v3',
    teamSize: 3,
    homeTeam: homeIds.map((id, index) => ({ playerId: id, name: `YOUR_USERNAME_H${index}` })),
    awayTeam: awayIds.map((id, index) => ({ playerId: id, name: `YOUR_USERNAME_A${index}` })),
    raceSummary: { home: 'PPP', away: 'PPP' },
    penaltySummary: { repeatTeammatePenalty: 0, repeatMatchupPenalty: 0, racePenalty: 0 },
  }
}

function series(seriesId: number, status: BalanceSeries['status']): BalanceSeries {
  return {
    seriesId,
    matchNumber: null,
    homeTeamNumber: null,
    awayTeamNumber: null,
    status,
    format: 'BEST_OF_THREE',
    teamSize: 3,
    homeWins: 0,
    awayWins: 0,
    winnerTeam: null,
    createdAt: '2026-01-01T00:00:00Z',
    finishedAt: null,
    homePlayers: [],
    awayPlayers: [],
    games: [],
    createdByNickname: null,
    canCancelAsStarter: false,
  }
}

function teamOf(ids: number[]): BalanceSeries['homePlayers'] {
  return ids.map((id) => ({ playerId: id, nickname: `YOUR_USERNAME_${id}`, race: 'P', mmr: null }))
}

function playedSeries(
  seriesId: number,
  status: BalanceSeries['status'],
  homeIds: number[],
  awayIds: number[],
  compositions: RaceComposition[],
): BalanceSeries {
  return {
    ...series(seriesId, status),
    matchNumber: 1,
    homePlayers: teamOf(homeIds),
    awayPlayers: teamOf(awayIds),
    games: compositions.map((raceComposition, index) => ({
      gameNumber: index + 1,
      raceComposition,
      status: 'UPCOMING',
      matchId: null,
      winnerTeam: null,
      homePlayers: [],
      awayPlayers: [],
    })),
  }
}

describe('buildSeriesLineups', () => {
  it('keeps each match as one lineup, a 3:3 one on random games unless another format is picked', () => {
    const twoVersusTwo: MultiBalanceMatch = { ...match([7, 8], [9, 10]), matchNumber: 2, matchType: '2v2', teamSize: 2 }
    expect(buildSeriesLineups([match([1, 2, 3], [4, 5, 6]), twoVersusTwo])).toEqual([
      { homePlayerIds: [1, 2, 3], awayPlayerIds: [4, 5, 6], format: 'RANDOM_THREE' },
      { homePlayerIds: [7, 8], awayPlayerIds: [9, 10] },
    ])
  })

  it('passes on the format picked for a match', () => {
    const planned: MultiBalanceMatch = { ...match([1, 2, 3], [4, 5, 6]), seriesPlan: { format: 'BEST_OF_THREE', games: [] } }
    expect(buildSeriesLineups([planned], { 1: 'BEST_OF_THREE' })).toEqual([
      { homePlayerIds: [1, 2, 3], awayPlayerIds: [4, 5, 6], format: 'BEST_OF_THREE' },
    ])
  })

  it('refuses a match with a player it cannot name by id', () => {
    expect(buildSeriesLineups([match([1, undefined, 3], [4, 5, 6])])).toBeNull()
    expect(buildSeriesLineups([])).toBeNull()
  })
})

describe('seriesStartBlock', () => {
  const roster = (ids: number[], unassignedId?: number): BalancePlayerOption[] =>
    ids.map((id) => ({ id, nickname: `YOUR_USERNAME_${id}`, tier: id === unassignedId ? 'UNASSIGNED' : 'A' }) as BalancePlayerOption)
  const threeVersusThree = match([1, 2, 3], [4, 5, 6])
  const twoVersusTwo: MultiBalanceMatch = { ...match([7, 8], [9, 10]), matchNumber: 2, matchType: '2v2', teamSize: 2 }

  it('lets 3:3 matches and planned 2:2 matches start', () => {
    const planned: MultiBalanceMatch = { ...twoVersusTwo, seriesPlan: { format: 'MIXED_THREE', games: [] } }
    expect(seriesStartBlock([threeVersusThree, planned], roster([1, 2, 3, 4, 5, 6, 7, 8, 9, 10]))).toBeNull()
  })

  it('says what keeps a result from starting', () => {
    expect(seriesStartBlock([match([1, undefined, 3], [4, 5, 6])], [])).toEqual({ reason: 'missingPlayers' })
    expect(seriesStartBlock([threeVersusThree], roster([1, 2, 3, 4, 5, 6], 5))).toEqual({
      reason: 'unassigned',
      nicknames: ['YOUR_USERNAME_5'],
    })
    expect(seriesStartBlock([threeVersusThree, twoVersusTwo], roster([1, 2, 3]))).toEqual({ reason: 'unplannable', matchNumber: 2 })
  })
})

describe('startedSeriesByMatch', () => {
  const planned = match([1, 2, 3], [4, 5, 6])

  it('finds the series of the same two teams, not an earlier one with the same match number', () => {
    const earlier = playedSeries(90, 'COMPLETED', [11, 12, 13], [14, 15, 16], ['PPT', 'PPP', 'PPZ'])
    const mine = playedSeries(100, 'IN_PROGRESS', [3, 1, 2], [4, 5, 6], ['PPP', 'PTZ', 'PPT'])
    expect(startedSeriesByMatch([planned], [mine, earlier])).toEqual({
      1: { seriesId: 100, compositions: ['PPP', 'PTZ', 'PPT'] },
    })
    expect(startedSeriesByMatch([planned], [earlier])).toEqual({})
  })

  it('keeps a series it found once it is over, with the races as they were played', () => {
    const remembered = startedSeriesByMatch(
      [planned],
      [playedSeries(100, 'IN_PROGRESS', [1, 2, 3], [4, 5, 6], ['PPP', 'PTZ', 'PPT'])],
    )
    const over = playedSeries(100, 'COMPLETED', [1, 2, 3], [4, 5, 6], ['PPP', 'PPZ', 'PPT'])
    expect(startedSeriesByMatch([planned], [over], remembered)).toEqual({
      1: { seriesId: 100, compositions: ['PPP', 'PPZ', 'PPT'] },
    })
    // Not read yet, or off the board by now: what was known stays.
    expect(startedSeriesByMatch([planned], [], remembered)).toEqual(remembered)
  })

  it('does not take an earlier series of the same teams for this result once it is over', () => {
    const over = playedSeries(90, 'COMPLETED', [1, 2, 3], [4, 5, 6], ['PPP', 'PTZ', 'PPT'])
    expect(startedSeriesByMatch([planned], [over])).toEqual({})
  })
})

describe('isOwnSeries', () => {
  it('is one the reader plays in or is to enter next, whatever the case of the name', () => {
    const running = {
      ...playedSeries(100, 'IN_PROGRESS', [1, 2, 3], [4, 5, 6], ['PPP']),
      createdByNickname: 'Starter',
    }
    expect(isOwnSeries(running, ' starter ')).toBe(true)
    expect(isOwnSeries(running, 'your_username_6')).toBe(true)
    expect(isOwnSeries(running, 'YOUR_USERNAME_7')).toBe(false)
    expect(isOwnSeries({ ...running, createdByNickname: null }, null)).toBe(false)
    expect(isOwnSeries({ ...running, createdByNickname: null }, '  ')).toBe(false)
  })
})

describe('offRaceAssignments', () => {
  const planned = match([1, 2, 3], [4, 5, 6])

  it('names who takes Terran and Zerg, home first', () => {
    expect(
      offRaceAssignments(
        { gameNumber: 2, raceComposition: 'PPT', homeRaces: ['P', 'T', 'P'], awayRaces: ['T', 'P', 'P'] },
        planned.homeTeam,
        planned.awayTeam,
      ),
    ).toEqual([{ race: 'T', players: ['YOUR_USERNAME_H1', 'YOUR_USERNAME_A0'] }])
  })

  it('is empty for an all-Protoss game', () => {
    expect(
      offRaceAssignments(
        { gameNumber: 1, raceComposition: 'PPP', homeRaces: ['P', 'P', 'P'], awayRaces: ['P', 'P', 'P'] },
        planned.homeTeam,
        planned.awayTeam,
      ),
    ).toEqual([])
  })
})

describe('series format choice', () => {
  const mixed: MultiBalanceMatch = {
    ...match([1, 2, 3], [4, 5, 6]),
    seriesPlan: {
      format: 'MIXED_THREE',
      games: [
        { gameNumber: 1, raceComposition: 'PPP', homeRaces: ['P', 'P', 'P'], awayRaces: ['P', 'P', 'P'] },
        { gameNumber: 2, raceComposition: 'PPT', homeRaces: ['T', 'P', 'P'], awayRaces: ['T', 'P', 'P'] },
        { gameNumber: 3, raceComposition: 'PPZ', homeRaces: ['P', 'Z', 'P'], awayRaces: ['Z', 'P', 'P'] },
      ],
    },
  }

  const protossOnly: MultiBalanceMatch = {
    ...match([1, 2, 3], [4, 5, 6]),
    seriesPlan: {
      format: 'BEST_OF_THREE',
      games: [1, 2, 3].map((gameNumber) => ({
        gameNumber,
        raceComposition: 'PPP' as const,
        homeRaces: ['P', 'P', 'P'] as Array<'P'>,
        awayRaces: ['P', 'P', 'P'] as Array<'P'>,
      })),
    },
  }
  const twoVersusTwo: MultiBalanceMatch = {
    ...match([1, 2], [3, 4]),
    matchType: '2v2',
    teamSize: 2,
    seriesPlan: {
      format: 'BEST_OF_THREE',
      games: [1, 2, 3].map((gameNumber) => ({
        gameNumber,
        raceComposition: 'PP' as const,
        homeRaces: ['P', 'P'] as Array<'P'>,
        awayRaces: ['P', 'P'] as Array<'P'>,
      })),
    },
  }

  it('offers random games first to every 3:3 match and mixing only to teams that could mix', () => {
    expect(seriesFormatOptions(mixed)).toEqual(['RANDOM_THREE', 'MIXED_THREE', 'BEST_OF_THREE'])
    expect(seriesFormatOptions(protossOnly)).toEqual(['RANDOM_THREE', 'BEST_OF_THREE'])
    expect(seriesFormatOptions(twoVersusTwo)).toEqual(['BEST_OF_THREE'])
    expect(canChooseSeriesFormat(mixed)).toBe(true)
    expect(canChooseSeriesFormat(protossOnly)).toBe(true)
    expect(canChooseSeriesFormat(twoVersusTwo)).toBe(false)
  })

  it('starts every 3:3 match on random games, one without a plan with nothing else to choose', () => {
    const planless = match([1, 2, 3], [4, 5, 6])
    expect(chosenSeriesFormat(mixed)).toBe('RANDOM_THREE')
    expect(chosenSeriesFormat(protossOnly)).toBe('RANDOM_THREE')
    expect(seriesFormatOptions(planless)).toEqual(['RANDOM_THREE'])
    expect(canChooseSeriesFormat(planless)).toBe(false)
    expect(chosenSeriesFormat(planless)).toBe('RANDOM_THREE')
    // 2:2 has no random games: its plan, or nothing to play without one.
    expect(chosenSeriesFormat(twoVersusTwo)).toBe('BEST_OF_THREE')
    expect(chosenSeriesFormat({ ...twoVersusTwo, seriesPlan: null })).toBeNull()
    expect(canChooseSeriesFormat({ ...twoVersusTwo, seriesPlan: null })).toBe(false)
  })

  it('plays the format picked for a match only when the match may play it', () => {
    expect(chosenSeriesFormat(mixed, { 1: 'MIXED_THREE' })).toBe('MIXED_THREE')
    expect(chosenSeriesFormat(mixed, { 1: 'BEST_OF_THREE' })).toBe('BEST_OF_THREE')
    expect(chosenSeriesFormat(mixed, { 2: 'BEST_OF_THREE' })).toBe('RANDOM_THREE')
    expect(chosenSeriesFormat(twoVersusTwo, { 1: 'RANDOM_THREE' })).toBe('BEST_OF_THREE')
    expect(chosenSeriesFormat(protossOnly, { 1: 'MIXED_THREE' })).toBe('RANDOM_THREE')
  })

  it('previews no games for random ones, which are drawn when the series starts', () => {
    expect(previewSeriesGames(mixed, 'RANDOM_THREE')).toEqual([])
  })

  it('previews three Protoss games when the mix is turned down', () => {
    expect(previewSeriesGames(mixed, 'MIXED_THREE').map((game) => game.raceComposition)).toEqual(['PPP', 'PPT', 'PPZ'])
    const protoss = previewSeriesGames(mixed, 'BEST_OF_THREE')
    expect(protoss.map((game) => game.raceComposition)).toEqual(['PPP', 'PPP', 'PPP'])
    expect(offRaceAssignments(protoss[1], mixed.homeTeam, mixed.awayTeam)).toEqual([])
  })
})

describe('orderBoardSeries', () => {
  const started = (seriesId: number, status: BalanceSeries['status'], matchNumber: number, createdAt: string) => ({
    ...series(seriesId, status),
    matchNumber,
    createdAt,
  })

  it('keeps match 1 left of match 2 when match 1 is over and match 2 still runs', () => {
    const ordered = orderBoardSeries([
      started(12, 'IN_PROGRESS', 2, '2026-10-05T10:00:00.200Z'),
      started(11, 'COMPLETED', 1, '2026-10-05T10:00:00.100Z'),
    ])

    expect(ordered.map((item) => item.matchNumber)).toEqual([1, 2])
  })

  it('shows multi-balances with a running series first, then the newest, each in match order', () => {
    const ordered = orderBoardSeries([
      started(31, 'COMPLETED', 1, '2026-10-05T12:00:00Z'),
      started(32, 'COMPLETED', 2, '2026-10-05T12:00:00Z'),
      started(21, 'COMPLETED', 1, '2026-10-05T11:00:00Z'),
      started(22, 'IN_PROGRESS', 2, '2026-10-05T11:00:00Z'),
      started(11, 'COMPLETED', 1, '2026-10-05T10:00:00Z'),
    ])

    expect(ordered.map((item) => item.seriesId)).toEqual([21, 22, 31, 32, 11])
  })

  it('does not join series of different multi-balances by their numbers alone', () => {
    // Match 1 of the later multi-balance was cancelled and is not listed.
    const ordered = orderBoardSeries([
      started(11, 'COMPLETED', 1, '2026-10-05T10:00:00Z'),
      started(22, 'IN_PROGRESS', 2, '2026-10-05T11:00:00Z'),
    ])

    expect(ordered.map((item) => item.seriesId)).toEqual([22, 11])
  })

  it('treats series without a match number as their own, running ones first', () => {
    const ordered = orderBoardSeries([
      series(2, 'IN_PROGRESS'),
      series(4, 'COMPLETED'),
      series(1, 'IN_PROGRESS'),
      series(3, 'COMPLETED'),
    ])

    expect(ordered.map((item) => item.seriesId)).toEqual([2, 1, 4, 3])
  })
})

describe('seriesTeamNumber', () => {
  it('keeps the team numbers of the multi-balance', () => {
    const second = { ...series(8, 'IN_PROGRESS'), matchNumber: 2, homeTeamNumber: 3, awayTeamNumber: 4 }
    expect([seriesTeamNumber(second, 'HOME'), seriesTeamNumber(second, 'AWAY')]).toEqual([3, 4])
    expect([seriesTeamNumber(series(1, 'IN_PROGRESS'), 'HOME'), seriesTeamNumber(series(1, 'IN_PROGRESS'), 'AWAY')]).toEqual([1, 2])
  })
})

describe('matchBalanceMetrics', () => {
  it('gives the win rate always and the MMR figures only when MMR is shown', () => {
    expect(
      matchBalanceMetrics({ ...match([1, 2, 3], [4, 5, 6]), homeMmr: 3000, awayMmr: 2961, mmrDiff: 39, expectedHomeWinRate: 0.53 }),
    ).toEqual({ expectedHomeWinRate: 0.53, mmrDiff: 39, averageTeamMmr: 2981 })
    expect(matchBalanceMetrics({ ...match([1, 2, 3], [4, 5, 6]), expectedHomeWinRate: 0.5 })).toEqual({
      expectedHomeWinRate: 0.5,
      mmrDiff: null,
      averageTeamMmr: null,
    })
  })
})

describe('teamLine', () => {
  it('joins the nicknames and marks a hidden player', () => {
    expect(
      teamLine([
        { playerId: 1, nickname: 'YOUR_USERNAME', race: 'P', mmr: null },
        { playerId: null, nickname: null, race: null, mmr: null },
      ]),
    ).toBe('YOUR_USERNAME, -')
  })
})
