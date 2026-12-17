export type TeamSide = 'HOME' | 'AWAY'
export type AssignedRace = 'P' | 'T' | 'Z'
export type PlayerRace = 'P' | 'T' | 'Z' | 'PT' | 'PZ' | 'TZ' | 'PTZ'
export type RaceComposition = 'PP' | 'PT' | 'PZ' | 'PPP' | 'PPT' | 'PPZ' | 'PTZ'
export type MatchTeamSide = TeamSide | 'UNKNOWN'

export type HealthResponse = {
  status: string
  service: string
}

export type BalancePlayerInput = {
  playerId?: number
  name: string
  mmr?: number
  assignedRace?: AssignedRace
}

export type BalancePlayerOption = {
  id: number
  nickname: string
  race: PlayerRace
  currentMmr?: number
  tier?: PlayerTierStatus
}

export type BalanceRequest = {
  groupId?: number
  playerIds?: number[]
  teamSize?: number
  players?: BalancePlayerInput[]
  raceComposition?: RaceComposition
}

export type BalanceResponse = {
  teamSize: number
  homeTeam: BalancePlayerInput[]
  awayTeam: BalancePlayerInput[]
  homeMmr?: number
  awayMmr?: number
  mmrDiff?: number
  expectedHomeWinRate?: number
}

export type MultiBalanceRequest = {
  groupId: number
  playerIds: number[]
  balanceMode?: MultiBalanceMode
  raceComposition?: RaceComposition
}

export type MultiBalanceMode =
  | 'MMR_FIRST'
  | 'RANDOM'
  | 'DIVERSITY_FIRST'
  | 'RACE_DISTRIBUTION_FIRST'

export type MultiBalanceMatch = {
  matchNumber: number
  matchType: '3v3' | '2v2'
  teamSize: number
  homeTeam: BalancePlayerInput[]
  awayTeam: BalancePlayerInput[]
  homeMmr?: number
  awayMmr?: number
  mmrDiff?: number
  expectedHomeWinRate?: number
  raceSummary: {
    home: string
    away: string
  }
  penaltySummary: {
    repeatTeammatePenalty: number
    repeatMatchupPenalty: number
    racePenalty: number
  }
  // How the two teams would play their series; the races follow the order of homeTeam and awayTeam.
  seriesPlan?: MultiBalanceSeriesPlan | null
}

export type MultiBalanceSeriesGame = {
  gameNumber: number
  raceComposition: RaceComposition
  homeRaces: AssignedRace[] | null
  awayRaces: AssignedRace[] | null
}

export type MultiBalanceSeriesPlan = {
  format: TournamentSeriesFormat
  games: MultiBalanceSeriesGame[]
}

export type MultiBalanceWaitingPlayer = {
  id: number
  nickname: string
}

export type MultiBalanceResponse = {
  balanceMode: MultiBalanceMode
  totalPlayers: number
  assignedPlayers: number
  waitingPlayers: MultiBalanceWaitingPlayer[]
  matchCount: number
  matches: MultiBalanceMatch[]
}

export type ParticipantRaceRequest = {
  playerId: number
  race: AssignedRace
}

export type MatchResultRequest = {
  winnerTeam: TeamSide
  participantRaces?: ParticipantRaceRequest[]
}

export type MatchResultUpdateRequest = MatchResultRequest & {
  raceComposition?: RaceComposition
}

export type ManualMatchCreateRequest = {
  groupId: number
  teamSize: number
  homePlayerIds: number[]
  awayPlayerIds: number[]
  winnerTeam: TeamSide
  raceComposition?: RaceComposition
  participantRaces?: ParticipantRaceRequest[]
  note?: string
}

export type RatingRecalculationRequest = {
  confirm?: boolean
  dryRun?: boolean
}

export type RatingRecalculationPlayerChangeResponse = {
  playerId: number | null
  nickname: string
  beforeMmr: number
  afterMmr: number
}

export type RatingRecalculationResponse = {
  processedMatches: number
  updatedPlayers: number
  durationMs: number
  status: string
  dryRun: boolean
  averageAbsoluteDeltaDifference: number
  samplePlayerChanges: RatingRecalculationPlayerChangeResponse[]
}

export type MatchConfirmationStatus =
  | 'CREATED'
  | 'REUSED_EXISTING'
  | 'DUPLICATE_REJECTED'
  | string

export type CreateGroupMatchResponse = {
  matchId: number | null
  confirmationStatus: MatchConfirmationStatus
  message: string | null
}

export type MatchResultParticipant = {
  playerId: number | null
  nickname: string
  team: MatchTeamSide
  assignedRace?: AssignedRace
  mmrBefore?: number
  mmrAfter?: number
  mmrDelta?: number
}

export type MatchResultResponse = {
  matchId: number
  winnerTeam: TeamSide
  kFactor: number
  homeExpectedWinRate?: number
  awayExpectedWinRate?: number
  participants: MatchResultParticipant[]
}

export type RecentMatchPlayer = {
  playerId: number | null
  nickname: string
  team: MatchTeamSide
  mmr?: number
  assignedRace: AssignedRace | null
}

export type RecentMatchItem = {
  matchId: number
  playedAt: string
  status: string | null
  winningTeam: TeamSide | null
  resultRecordedAt: string | null
  resultRecordedByNickname: string | null
  homeRaceComposition: string | null
  awayRaceComposition: string | null
  homeTeam: RecentMatchPlayer[]
  awayTeam: RecentMatchPlayer[]
  homeMmr?: number
  awayMmr?: number
  mmrDiff?: number
  canEditRaceComposition: boolean
  racesRecorded: boolean
}

export type MatchHistoryPage = {
  items: RecentMatchItem[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export type MatchHistoryFilters = {
  fromDate?: string
  toDate?: string
}

export type RankingItem = {
  rank: number
  nickname: string
  race: PlayerRace
  tier: PlayerTierStatus
  currentMmr?: number
  wins: number
  losses: number
  games: number
  winRate: number
  streak: string
  last10: string
  mmrDelta?: number
  isNew?: boolean
  // The highest and lowest MMR the player has had, over their matches and now. Left out with no
  // match yet, and for a reader who may not see MMR.
  peakMmr?: number
  lowestMmr?: number
}

export type RankingResponse = RankingItem[]

export type PlayerTier =
  | 'S+'
  | 'S'
  | 'S-'
  | 'A+'
  | 'A'
  | 'A-'
  | 'B+'
  | 'B'
  | 'B-'
  | 'C+'
  | 'C'
  | 'C-'
  | 'D+'
  | 'D'
  | 'D-'

export type PlayerTierStatus = PlayerTier | 'UNASSIGNED'

export type PlayerLifecycleStatus = 'ACTIVE' | 'INACTIVE' | 'WITHDRAWN' | 'ANONYMIZED'

export type PlayerRosterItem = {
  id: number
  nickname: string
  race: PlayerRace
  tier: PlayerTierStatus
  baseMmr?: number
  baseTier?: PlayerTierStatus
  currentMmr?: number
  lastTierSnapshotAt?: string
  lastTierSnapshotMmr?: number
  lastTierSnapshotTier?: PlayerTierStatus
  liveTier?: PlayerTierStatus
  wins: number
  losses: number
  games: number
  active?: boolean
  identityHidden?: boolean
  lifecycleStatus?: PlayerLifecycleStatus
  identityRetainedUntil?: string
  chatLeftAt?: string
  chatLeftReason?: string
  chatRejoinedAt?: string
  isOwnPlayer?: boolean
  // 휴면: when an admin set the player aside. Only admins who ask for dormant players get these rows.
  dormantAt?: string
}

export type GroupPlayerLastParticipationResponse = {
  lastPlayedAt: string | null
}

export type GroupDormantPlayerItem = {
  playerId: number
  nickname: string
}

export type GroupPlayerTierBoardItem = Pick<
  PlayerRosterItem,
  'id' | 'nickname' | 'race' | 'tier' | 'liveTier' | 'active'
>

export type GroupPlayerUpdateRequest = {
  nickname?: string
  race?: PlayerRace
  tier?: PlayerTierStatus
  active?: boolean
  chatLeftAt?: string | null
  chatLeftReason?: string | null
  chatRejoinedAt?: string | null
}

export type GroupPlayerMmrUpdateRequest = {
  mmr: number
}

export type GroupDashboardKpiSummary = {
  totalPlayers: number
  topMmr: number
  averageMmr: number
  totalGames: number
}

export type GroupDashboardTopRankingPreviewItem = {
  rank: number
  nickname: string
  race: PlayerRace
  currentMmr: number
  winRate: number
}

export type GroupDashboardRecentBalanceTeamPlayer = {
  nickname: string
  mmr: number
}

export type GroupDashboardRecentBalancePreview = {
  matchId: number
  homeTeam: GroupDashboardRecentBalanceTeamPlayer[]
  awayTeam: GroupDashboardRecentBalanceTeamPlayer[]
  homeMmr: number
  awayMmr: number
  mmrDiff: number
  createdAt: string
}

export type GroupDashboardMyRaceStat = {
  race: PlayerRace
  wins: number
  losses: number
  games: number
  winRate: number
}

export type GroupDashboardMyRaceSummary = {
  linked: boolean
  nickname: string | null
  wins: number
  losses: number
  games: number
  winRate: number
  byRace: GroupDashboardMyRaceStat[]
}

export type GroupDashboardMyGameTypeStat = {
  gameType: string
  wins: number
  losses: number
  games: number
  winRate: number
}

export type GroupDashboardMyGameTypeSummary = {
  linked: boolean
  nickname: string | null
  wins: number
  losses: number
  games: number
  winRate: number
  byGameType: GroupDashboardMyGameTypeStat[]
}

export type GroupDashboardMyTeammateStat = {
  nickname: string
  wins: number
  losses: number
  games: number
  winRate: number
  currentWinStreak: number
}

export type GroupDashboardMyTeammateSummary = {
  linked: boolean
  nickname: string | null
  minGames: number
  bestDuos: GroupDashboardMyTeammateStat[]
  frequentTeammates: GroupDashboardMyTeammateStat[]
  streakPartners: GroupDashboardMyTeammateStat[]
}

export type GroupDashboardResponse = {
  currentKFactor: number
  kpiSummary: GroupDashboardKpiSummary
  topRankingPreview: GroupDashboardTopRankingPreviewItem[]
  recentBalancePreview: GroupDashboardRecentBalancePreview | null
  myRaceSummary: GroupDashboardMyRaceSummary
  myGameTypeSummary: GroupDashboardMyGameTypeSummary
  myTeammateSummary: GroupDashboardMyTeammateSummary
}

export type GroupPlayerRaceStat = {
  race: PlayerRace
  wins: number
  losses: number
  games: number
  winRate: number
}

export type GroupPlayerGameTypeStat = {
  gameType: string
  wins: number
  losses: number
  games: number
  winRate: number
}

export type GroupPlayerRaceStatsItem = {
  playerId: number
  nickname: string
  race: PlayerRace
  wins: number
  losses: number
  games: number
  winRate: number
  byRace: GroupPlayerRaceStat[]
  byGameType: GroupPlayerGameTypeStat[]
}

export type CaptainDraftTeam = 'HOME' | 'AWAY' | 'UNASSIGNED'

// HOST: the host fills both teams in, seen by everyone. CAPTAINS: each captain hands their own team
// in a round at a time, and a team's players are shown to the other team once both are in.
export type CaptainDraftEntryMode = 'HOST' | 'CAPTAINS'

export type CaptainDraftCreateRequest = {
  title?: string
  participantPlayerIds: number[]
  captainPlayerIds: number[]
  setsPerRound?: number
  // How many rounds (1 to 7, four if left out), and each set's team size (3, 2 or 1) in play order.
  roundCount?: number
  setSizes?: number[]
  entryMode?: CaptainDraftEntryMode
}

// What a captain hands in at once: every regular round (MAIN), then the ace decider (ACE) if played.
export type CaptainDraftLineupStage = 'MAIN' | 'ACE'

// A captain's line-up, handed in once: their team's players in every set of the stage, every slot filled.
export type CaptainDraftLineupRequest = {
  stage: CaptainDraftLineupStage
  sets: Array<{ roundNumber: number; setNumber: number; playerIds: number[] }>
}

// Which team has handed a stage's line-up in, and whether both have (then shown to everyone).
export type CaptainDraftStageLineup = {
  stage: CaptainDraftLineupStage
  homeSubmitted: boolean
  awaySubmitted: boolean
  revealed: boolean
}

export type CaptainDraftEntryModeRequest = {
  entryMode: CaptainDraftEntryMode
}

// The ace decider for a draft whose rounds ended level: one set of teamSize a side.
export type CaptainDraftAceRequest = {
  teamSize: number
}

export type CaptainDraftPickRequest = {
  captainPlayerId: number
  pickedPlayerId: number
}

// One set as the host fills it in: its races, and each side slot by slot (null leaves a slot empty).
export type CaptainDraftEntryUpdateItem = {
  roundNumber: number
  setNumber: number
  raceCode: string | null
  homePlayerIds: Array<number | null>
  awayPlayerIds: Array<number | null>
  requiredTier: string | null
  winnerTeam: TeamSide | null
}

export type CaptainDraftEntriesUpdateRequest = {
  entries: CaptainDraftEntryUpdateItem[]
}

// A past or running draft in the list of records. Its results stay with the draft and never move MMR.
export type CaptainDraftSummary = {
  draftId: number
  title: string
  createdAt: string
  status: 'DRAFTING' | 'READY' | string
  homeCaptainNickname: string
  awayCaptainNickname: string
  participantCount: number
  roundCount: number
  setsPerRound: number
  homeRoundWins: number
  awayRoundWins: number
  homeSetWins: number
  awaySetWins: number
  decidedSets: number
  totalSets: number
  // Who started it, by nickname as it was then; none for drafts from before that was kept.
  createdByNickname?: string | null
  // An ace decider was played; it counts as one more round. roundCount is the regular rounds.
  aceDecider?: boolean
}

/** A page of the records, newest first, and whether older ones follow it. */
export type CaptainDraftListResponse = {
  drafts: CaptainDraftSummary[]
  hasMore: boolean
}

export type CaptainDraftUnpickRequest = {
  playerId: number
}

export type CaptainDraftParticipant = {
  playerId: number | null
  nickname: string
  race: PlayerRace
  team: CaptainDraftTeam
  captain: boolean
  pickOrder: number | null
}

export type CaptainDraftPickLog = {
  pickOrder: number
  captainPlayerId: number | null
  captainNickname: string
  pickedPlayerId: number | null
  pickedPlayerNickname: string
  team: CaptainDraftTeam
}

export type CaptainDraftEntryPlayer = {
  playerId: number | null
  nickname: string
}

// A set: a team game of teamSize a side (3:3 or 2:2; 1 for sets written before team games), each
// side slot by slot with null where a slot is empty.
export type CaptainDraftEntry = {
  roundNumber: number
  // The set's own races (P, T, Z, R for random), e.g. PPT for a 3:3 game, PT for a 2:2 one.
  roundCode: string
  setNumber: number
  teamSize: number
  requiredTier: string | null
  homePlayers: Array<CaptainDraftEntryPlayer | null>
  awayPlayers: Array<CaptainDraftEntryPlayer | null>
  winnerTeam: TeamSide | null
  // With a result: who put it in (nickname as it was then) and when; none for older results.
  resultRecordedByNickname?: string | null
  resultRecordedAt?: string | null
  // A side kept from this reader (every slot null): its stage is not in for both teams, and the
  // reader is not on that team.
  homeHidden?: boolean
  awayHidden?: boolean
  // The set of the extra round played when the regular rounds ended level (에이스 결정전).
  aceDecider?: boolean
}

export type CaptainDraftResponse = {
  draftId: number
  groupId: number
  title: string
  createdAt: string
  createdByNickname?: string | null
  status: 'DRAFTING' | 'READY' | string
  setsPerRound: number
  participantCount: number
  currentTurnTeam: CaptainDraftTeam
  homeCaptainPlayerId: number | null
  homeCaptainNickname: string
  awayCaptainPlayerId: number | null
  awayCaptainNickname: string
  participants: CaptainDraftParticipant[]
  picks: CaptainDraftPickLog[]
  entries: CaptainDraftEntry[]
  entryMode?: CaptainDraftEntryMode
  // The reader's team, from the player linked to their account, and whether they captain it.
  viewerTeam?: TeamSide | null
  viewerCaptain?: boolean
  // Each stage's line-ups, for a draft run by its captains.
  lineups?: CaptainDraftStageLineup[]
}

export type AccessRole = 'SUPER_ADMIN' | 'ADMIN' | 'MEMBER' | 'BLOCKED'

export type AccessMeResponse = {
  email: string
  nickname: string | null
  role: AccessRole
  admin: boolean
  superAdmin: boolean
  allowed: boolean
  canViewMmr: boolean
  preferredRace: PlayerRace | null
  matchResultEditor: boolean
}

export type AccessEmailEntry = {
  email: string
  nickname: string | null
  canViewMmr: boolean
}

export type AccessAdminListResponse = {
  superAdmins: AccessEmailEntry[]
  admins: AccessEmailEntry[]
}

export type AccessAllowedEmailListResponse = {
  allowedUsers: AccessEmailEntry[]
}

export type AccessResultEditorListResponse = {
  resultEditors: AccessEmailEntry[]
}

export type OperationAuditLogItem = {
  id: number
  action: string
  actorNickname?: string
  targetType: string
  targetId?: number
  targetLabel?: string
  groupId?: number
  summary: string
  details?: string
  createdAt: string
}

export type OperationAuditLogPage = {
  items: OperationAuditLogItem[]
  page: number
  size: number
  totalElements: number
  totalPages: number
  first: boolean
  last: boolean
}

export type OperationAuditLogFilters = {
  fromDate?: string
  toDate?: string
  actor?: string
  action?: string
  content?: string
  target?: string
}

export type NoticeItem = {
  id: number
  title: string
  content: string
  authorNickname?: string
  createdAt: string
  updatedAt: string
  adminOnly: boolean
  voteStatus?: NoticeVoteStatus
}

// Whether a notice asks members to vote on its options.
export type NoticeVoteStatus = 'NONE' | 'OPEN' | 'CLOSED'

export type NoticeVoteOption = {
  id: number
  label: string
  count: number
  // The reader's own vote is on this option.
  mine: boolean
  // Nicknames of those who chose it, in the order they voted; null for a voter without one.
  // Missing or null altogether when the vote is anonymous.
  voters?: (string | null)[] | null
}

/** The vote on a notice: its options with how many chose each, and the reader's own choice. */
export type NoticeVote = {
  status: 'OPEN' | 'CLOSED'
  // An anonymous vote shows counts only; a named one lists the voters under each option.
  anonymous: boolean
  // Voters may add options of their own while the vote is open.
  allowAdditions: boolean
  // What this reader may do now.
  canAddOption: boolean
  canRemoveOptions: boolean
  totalVoters: number
  myOptionId?: number | null
  options: NoticeVoteOption[]
  // A voter may choose more than one option; totalVoters then counts people, not choices.
  // Missing while a backend from before multiple choice is still answering.
  multiple?: boolean
  myOptionIds?: number[]
}

/** A vote taken off its notice but kept; only admins are sent it, for the edit form. */
export type NoticeVoteKept = {
  options: string[]
  totalVoters: number
  anonymous: boolean
  allowAdditions: boolean
  multiple?: boolean
}

export type NoticeTitle = {
  title: string
  createdAt: string
}

export type NoticeListItem = {
  id: number
  title: string
  authorNickname?: string
  createdAt: string
  adminOnly: boolean
  read: boolean
  // An edit of this notice was announced again; unread, it is marked as edited in the list.
  revised: boolean
  likeCount: number
  commentCount: number
  // Members are being asked to vote on this notice.
  voteOpen?: boolean
  // People who have opened the notice, each counted once.
  viewCount?: number
  // People who have voted, whatever they chose; missing or null for a notice that asks for no vote.
  voteCount?: number | null
}

export type NoticeList = {
  notices: NoticeListItem[]
  readCount: number
  unreadCount: number
}

export type NoticeComment = {
  id: number
  // The comment this one answers; a comment on the notice itself has none.
  parentId?: number | null
  authorNickname?: string
  content: string
  createdAt: string
  edited?: boolean
  // Deleted while it had replies: an emptied place that only holds its replies together.
  deleted?: boolean
  likeCount?: number
  likedByMe?: boolean
  mine: boolean
  canDelete: boolean
}

export type NoticeDetail = {
  id: number
  title: string
  content: string
  authorNickname?: string
  createdAt: string
  updatedAt: string
  adminOnly: boolean
  likeCount: number
  likedByMe: boolean
  comments: NoticeComment[]
  // Missing or null for a notice that asks for no vote.
  vote?: NoticeVote | null
  // People who have opened the notice, each counted once, this reader included.
  viewCount?: number
  // Missing or null unless the reader is an admin and the notice keeps a vote that was taken off it.
  voteKept?: NoticeVoteKept | null
}

export type NoticeCreateRequest = {
  title: string
  content: string
  adminOnly?: boolean
  // 'OPEN' asks members to vote on the notice.
  voteStatus?: NoticeVoteStatus
  // What can be voted for, in order; left out, the vote is 찬성 or 반대.
  voteOptions?: string[]
  // Left out, the vote is anonymous.
  voteAnonymous?: boolean
  // Voters may add options of their own; left out, they may not.
  voteAllowAdditions?: boolean
}

export type NoticeUpdateRequest = {
  title: string
  content: string
  adminOnly?: boolean
  // Announce the edit again: the notice turns unread for members and they are notified.
  notify?: boolean
  // Left out, the vote stays as it is.
  voteStatus?: NoticeVoteStatus
  // Left out, each stays as it is. The options can be changed only while nobody has voted, and an
  // anonymous vote that has votes cannot be made a named one (422).
  voteOptions?: string[]
  voteAnonymous?: boolean
  voteAllowAdditions?: boolean
}

export type NoticeImageUpload = {
  id: number
}

// The member boards, as they are named in a path.
export type BoardKind = 'free' | 'anonymous' | 'video'

export type BoardPostListItem = {
  id: number
  title: string
  // The YouTube video of a post on the video board; missing on the other boards.
  videoId?: string | null
  // Missing on the anonymous board, for everyone.
  authorNickname?: string | null
  createdAt: string
  commentCount: number
  likeCount: number
  // People who have opened the post, each counted once.
  viewCount: number
  mine: boolean
}

export type BoardPostList = {
  posts: BoardPostListItem[]
  total: number
  page: number
  pageSize: number
}

export type BoardComment = {
  id: number
  // Missing on the anonymous board when the comment is by whoever wrote the post.
  authorNickname?: string | null
  byPostAuthor: boolean
  content: string
  createdAt: string
  mine: boolean
  canDelete: boolean
}

export type BoardPostDetail = {
  id: number
  board: 'FREE' | 'ANONYMOUS' | 'VIDEO'
  title: string
  content: string
  // The YouTube video of a post on the video board, played on its page; missing on the other boards.
  videoId?: string | null
  authorNickname?: string | null
  createdAt: string
  edited: boolean
  mine: boolean
  canEdit: boolean
  canDelete: boolean
  likeCount: number
  likedByMe: boolean
  viewCount: number
  comments: BoardComment[]
}

/** A post found by the search: a notice or a post on the free board. */
export type BoardSearchItem = {
  kind: 'NOTICE' | 'FREE' | 'VIDEO'
  id: number
  title: string
  // A stretch of the text around the first match, or its beginning when only the title matched.
  snippet: string
  authorNickname?: string | null
  createdAt: string
  adminOnly: boolean
  viewCount: number
  commentCount: number
  likeCount: number
  // Missing or null unless the post is a notice that asks for a vote.
  voteCount?: number | null
}

export type BoardSearchResult = {
  query: string
  results: BoardSearchItem[]
  total: number
  page: number
  pageSize: number
}

// FIRST/LAST: by the order the pinball balls arrived in. CANNON: one winner a cannon shot.
export type PrizeDrawMode = 'FIRST' | 'LAST' | 'CANNON'

export type PrizeDrawWinner = {
  place: number
  name: string
  // The roster player the winner was picked as; missing for a name typed by hand, or once the member left.
  playerId?: number | null
  prize?: string | null
}

/** The record of a prize draw that was run: who won which place and prize. */
export type PrizeDraw = {
  id: number
  title: string
  // FIRST: the first balls to arrive won. LAST: the last ones did. CANNON: drawn shot by shot.
  mode: PrizeDrawMode
  entrantCount: number
  createdAt: string
  savedByNickname?: string | null
  canDelete: boolean
  winners: PrizeDrawWinner[]
}

export type PrizeDrawList = {
  // Newest first.
  draws: PrizeDraw[]
  // The reader may run a draw and save its outcome.
  canRun: boolean
}

export type PrizeDrawSaveRequest = {
  title: string
  mode: PrizeDrawMode
  entrantCount: number
  winners: { place: number; name: string; playerId?: number; prize?: string }[]
}

export type NicknameRequestStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'CANCELED'

export type NicknameRequest = {
  id: number
  // The nickname the account showed when it asked; missing when it had none.
  currentNickname?: string | null
  desiredNickname: string
  reason?: string | null
  status: NicknameRequestStatus
  adminNote?: string | null
  // The admin who decided it; missing while it waits and for an admin without a nickname.
  processedByNickname?: string | null
  processedAt?: string | null
  createdAt: string
  mine: boolean
  canCancel: boolean
  canDecide: boolean
}

export type NicknameRequestList = {
  // The reader's own requests, newest first.
  mine: NicknameRequest[]
  // Everyone's requests, those still waiting first; empty unless the reader is an admin.
  received: NicknameRequest[]
  admin: boolean
  currentNickname?: string | null
}

export type LedgerExpenseType = 'FIXED' | 'VARIABLE'

export type LedgerIncomeEntry = {
  id: number
  entryDate: string
  category: string
  amount: number
  memo?: string
  authorNickname?: string
  createdAt: string
}

export type LedgerIncomeEntryCreateRequest = {
  entryDate: string
  category: string
  amount: number
  memo?: string
}

export type LedgerIncomeEntryUpdateRequest = LedgerIncomeEntryCreateRequest

export type LedgerExpenseEntry = {
  id: number
  entryDate: string
  expenseType: LedgerExpenseType
  category: string
  target?: string
  amount: number
  memo?: string
  authorNickname?: string
  createdAt: string
}

export type LedgerExpenseEntryCreateRequest = {
  entryDate: string
  expenseType: LedgerExpenseType
  category: string
  target?: string
  amount: number
  memo?: string
}

export type LedgerExpenseEntryUpdateRequest = LedgerExpenseEntryCreateRequest

export type LedgerCategoriesResponse = {
  categories: string[]
}

export type LedgerDashboardBalancePoint = {
  date: string
  change: number
  balance: number
}

export type LedgerDashboardMonthItem = {
  month: string
  income: number
  incomeCount: number
  fixedExpense: number
  variableExpense: number
  totalExpense: number
  expenseCount: number
  serverCostReimbursed: number
  net: number
  endBalance: number
}

export type LedgerDashboardCategoryItem = {
  category: string
  amount: number
  count: number
}

export type LedgerDashboardResponse = {
  asOfDate: string | null
  startingBalanceDate: string | null
  startingBalance: number
  totalIncome: number
  incomeCount: number
  totalFixedExpense: number
  totalVariableExpense: number
  totalExpense: number
  expenseCount: number
  currentBalance: number
  serverCostReimbursed: number
  serverCostPending: number
  serverCostMissingKrwCount: number
  balanceTimeline: LedgerDashboardBalancePoint[]
  months: LedgerDashboardMonthItem[]
  expenseCategories: LedgerDashboardCategoryItem[]
}

export type GroupPlayerTeammateStat = {
  playerId: number
  nickname: string
  wins: number
  losses: number
  games: number
  winRate: number
  currentWinStreak: number
}

export type GroupPlayerTeammateStats = {
  playerId: number
  nickname: string
  wins: number
  losses: number
  games: number
  winRate: number
  teammates: GroupPlayerTeammateStat[]
}

export type LedgerServerCost = {
  id: number
  serviceName: string
  billingMonth: string
  chargedDate: string
  usdAmount: number | null
  krwAmount: number | null
  paidBy: string | null
  reimbursedDate: string | null
  memo: string | null
  authorNickname: string | null
  createdAt: string
}

export type LedgerServerCostRequest = {
  serviceName: string
  billingMonth: string
  chargedDate: string
  usdAmount: number | null
  krwAmount: number | null
  paidBy: string | null
  reimbursedDate: string | null
  memo: string | null
}

export type LedgerImportRowError = {
  rowNumber: number
  reason: string
}

export type LedgerImportResponse = {
  importedCount: number
  skippedRows: LedgerImportRowError[]
}

export type PointReason =
  | 'DAILY_LOGIN'
  | 'MENU_VISIT'
  | 'MATCH_RESULT'
  | 'MATCH_RESULT_REVERSED'
  | 'ADJUSTMENT'
  | 'PREDICTION_HIT'
  | 'PREDICTION_HIT_REVERSED'
  | 'NOTICE_READ'
  | 'NOTICE_LIKE'
  | 'NOTICE_COMMENT'
  | 'NOTICE_COMMENT_LIKE'
  | 'MATCH_CONFIRM'
  | 'MATCH_CONFIRM_REVERSED'
  | 'BOARD_POST'
  | 'BOARD_POST_REVERSED'
  | 'BOARD_COMMENT'
  | 'BOARD_LIKE'
  | 'CAPTAIN_DRAFT'
  | 'CAPTAIN_DRAFT_REVERSED'
  // Given back when emails were grouped as one person: what was earned twice for the same thing.
  | 'PERSON_MERGE'

// Points per time and the most times a day (for prediction hits, the most points a day).
export type PointPolicyCapped = {
  points: number
  dailyCap: number
}

export type PointPolicyResponse = {
  // Missing while a backend from before menu attendance is still answering.
  menuVisit?: PointPolicyCapped
  matchResult: PointPolicyCapped
  matchConfirm: PointPolicyCapped
  matchConfirmWindowHours: number
  predictionHit: PointPolicyCapped
  // Reading, liking and commenting on a notice, each once per notice.
  noticeAction: number
  noticeCommentLike: PointPolicyCapped
  boardPost: PointPolicyCapped
  boardComment: PointPolicyCapped
  boardLike: PointPolicyCapped
  // Captaining a regular draft; missing while a backend from before it is still answering.
  captainDraft?: PointPolicyCapped
}

/** An email one person signs in with, as 같은 사람 묶기 shows it to super admins. */
export type AccessPersonMember = {
  email: string
  nickname: string | null
  // Still on an access list; one that lost access stays grouped until taken out.
  hasAccess: boolean
}

export type AccessPerson = {
  id: number
  displayName: string
  members: AccessPersonMember[]
}

/** Emails whose nicknames are one name with or without "(number)"; personId when some are grouped already. */
export type AccessPersonSuggestion = {
  displayName: string
  personId: number | null
  members: AccessPersonMember[]
}

export type AccessPersonCandidate = {
  email: string
  nickname: string | null
  personId: number | null
}

export type AccessPeopleOverview = {
  people: AccessPerson[]
  suggestions: AccessPersonSuggestion[]
  candidates: AccessPersonCandidate[]
}

export type PointHistoryItem = {
  reason: PointReason | string
  amount: number
  kstDate: string
  // Both are null on another member's row: they see the day, not the time.
  memo: string | null
  createdAt: string | null
}

/** After an attendance menu is opened: whether it paid now, and the day's count against the cap. */
export type PointMenuVisitResponse = {
  earned: boolean
  menusToday: number
  dailyCap: number
}

export type PointSummaryResponse = {
  balance: number
  // Menu attendance; missing while a backend from before it is still answering.
  menuVisitsToday?: number
  menuVisitDailyCap?: number
  menuVisitPoints?: number
  // The attendance menus that paid today, by key (AttendanceMenu on the backend).
  menusVisitedToday?: string[]
  matchResultsToday: number
  matchResultDailyCap: number
  matchResultPoints: number
  predictionPointsToday: number
  predictionHitDailyCap: number
  predictionHitPoints: number
  matchConfirmsToday: number
  matchConfirmDailyCap: number
  matchConfirmPoints: number
  matchConfirmWindowHours: number
  // Missing while a backend from before comment likes is still answering.
  noticeCommentLikesToday?: number
  noticeCommentLikeDailyCap?: number
  noticeCommentLikePoints?: number
  recent: PointHistoryItem[]
}

export type PointRankingEntry = {
  rank: number
  // Opens the entry's monthly history.
  accountId: number | null
  nickname: string | null
  points: number
}

export type PointReasonTotal = {
  reason: PointReason | string
  count: number
  points: number
}

export type PointMonthlyHistory = {
  month: string
  accountId: number
  nickname: string | null
  points: number
  reasons: PointReasonTotal[]
  entries: PointHistoryItem[]
}

export type PointRankingResponse = {
  month: string
  entries: PointRankingEntry[]
}

export type TeamTournamentStatus = 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED'
export type TournamentSeriesRound = 'SEMIFINAL' | 'FINAL' | 'THIRD_PLACE'
// RANDOM_THREE: a multi-balance 3:3 series only, three different games drawn when it starts.
export type TournamentSeriesFormat = 'BEST_OF_THREE' | 'MIXED_THREE' | 'RANDOM_THREE'
// PLAYED: result recorded. NEXT: its match waits for a result. UPCOMING: not set up yet.
// SKIPPED: the series ended before it.
export type TournamentGameStatus = 'PLAYED' | 'NEXT' | 'UPCOMING' | 'SKIPPED'

export type TournamentPlayer = {
  playerId: number | null
  nickname: string | null
  race: string | null
  mmr: number | null
}

export type TournamentTeam = {
  teamId: number
  teamNumber: number
  finalRank: number | null
  totalMmr: number | null
  members: TournamentPlayer[]
}

export type TournamentGamePlayer = {
  playerId: number | null
  nickname: string | null
  assignedRace: AssignedRace | null
}

export type TournamentGame = {
  gameNumber: number
  raceComposition: RaceComposition | null
  status: TournamentGameStatus
  matchId: number | null
  winnerTeam: TeamSide | null
  homePlayers: TournamentGamePlayer[]
  awayPlayers: TournamentGamePlayer[]
}

export type TournamentSeries = {
  seriesId: number
  round: TournamentSeriesRound
  bracketSlot: number
  format: TournamentSeriesFormat
  status: 'IN_PROGRESS' | 'COMPLETED'
  homeTeamNumber: number
  awayTeamNumber: number
  homeWins: number
  awayWins: number
  winnerTeamNumber: number | null
  games: TournamentGame[]
}

export type TeamTournament = {
  tournamentId: number
  status: TeamTournamentStatus
  teamCount: number
  createdAt: string
  finishedAt: string | null
  waitingPlayers: TournamentPlayer[]
  teams: TournamentTeam[]
  series: TournamentSeries[]
}

export type LatestTeamTournamentResponse = {
  tournament: TeamTournament | null
}

export type NotificationItem = {
  id: number
  kind: 'NOTICE' | 'PREDICTION' | string
  title: string
  body: string | null
  link: string | null
  createdAt: string
  read: boolean
}

export type NotificationList = {
  notifications: NotificationItem[]
  unreadCount: number
}

export type PushConfig = {
  enabled: boolean
  publicKey: string | null
}

export type BalanceSeriesStatus = 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED'

// A series played after a multi-balance; its games read like a tournament series' games.
export type BalanceSeries = {
  seriesId: number
  // Its match in the multi-balance and the team numbers shown there; null for older series.
  matchNumber: number | null
  homeTeamNumber: number | null
  awayTeamNumber: number | null
  status: BalanceSeriesStatus
  format: TournamentSeriesFormat
  teamSize: number
  homeWins: number
  awayWins: number
  winnerTeam: TeamSide | null
  createdAt: string
  finishedAt: string | null
  homePlayers: TournamentPlayer[]
  awayPlayers: TournamentPlayer[]
  games: TournamentGame[]
  // The nickname of whoever the series is waiting on for its next result; null when unknown.
  createdByNickname: string | null
  // The reader started it and no game has a result yet, so they may cancel it. Admins may cancel
  // any running series whatever this says.
  canCancelAsStarter: boolean
}

export type BalanceSeriesList = {
  series: BalanceSeries[]
  // Given by a start only: the reader's own earlier series without a result that shared a player
  // with the new lineups, cancelled so the new ones could start.
  replacedSeriesIds?: number[]
}

export type BalanceSeriesLineup = {
  homePlayerIds: number[]
  awayPlayerIds: number[]
  // Teams that could mix may still play the all-Protoss game best of three.
  format?: TournamentSeriesFormat
}

export type PrizeEventStatus = 'OPEN' | 'CONFIRMED' | 'CANCELLED'

// What ranks a prize event's period: points earned, finished matches played, or numbers counted
// outside the site that the admin who starts the event enters (MANUAL, e.g. chat messages).
export type PrizeEventMetric = 'POINTS' | 'GAMES' | 'MANUAL'

// A points event's candidate is a point account; a matches-played one's is a player.
export type PrizeCandidate = {
  rank: number
  pointAccountId: number | null
  nickname: string | null
  // Points earned, or matches played in a GAMES event.
  points: number
  playerId?: number | null
}

export type PrizeWinner = {
  place: number
  nickname: string | null
  points: number
  prize: string | null
  amount: number
  ledgerLinked: boolean
}

export type PrizeEvent = {
  eventId: number
  title: string
  periodStart: string
  periodEnd: string
  winnerCount: number
  status: PrizeEventStatus
  confirmedAt: string | null
  candidates: PrizeCandidate[]
  winners: PrizeWinner[]
  // Missing while a backend from before the choice is still answering.
  metric?: PrizeEventMetric
  // MANUAL only: what its numbers count, as the admin named it.
  unitLabel?: string | null
}

export type PrizeEventCreateRequest = {
  title: string
  periodStart: string
  periodEnd: string
  winnerCount: number
  metric: PrizeEventMetric
  // MANUAL only.
  unitLabel?: string
  entries?: PrizeEventEntry[]
}

// A player's number in a MANUAL event, as counted outside the site.
export type PrizeEventEntry = {
  playerId: number
  score: number
}

// A MANUAL event's number as stored, with the player's nickname; read by a super admin to edit it.
export type PrizeEventEntryRow = {
  playerId: number
  nickname: string
  score: number
}

export type PrizeWinnerPick = {
  pointAccountId: number | null
  playerId: number | null
  prize: string | null
  amount: number
}

export type PrizeEventConfirmRequest = {
  paidOn: string | null
  winners: PrizeWinnerPick[]
}

// A confirmed winner, named by place, with the prize and amount it should have.
export type PrizeWinnerUpdate = {
  place: number
  prize: string | null
  amount: number
}

// A super admin's correction of a confirmed event; paidOn dates a prize booked for the first time.
export type PrizeEventResultUpdateRequest = {
  title: string
  paidOn: string | null
  winners: PrizeWinnerUpdate[]
}

export type TeamScoreEntry = {
  rank: number
  playerId: number
  nickname: string | null
  points: number
  championships: number
  runnerUps: number
  thirdPlaces: number
  tournaments: number
  seriesWins: number
  seriesLosses: number
  seriesWinRate: number | null
  wins: number
  losses: number
  winRate: number | null
}

export type TeamScoreBoard = {
  entries: TeamScoreEntry[]
}

// OPEN: picks taken. CLOSED: waiting for the result. RESOLVED: result in.
export type PredictionState = 'OPEN' | 'CLOSED' | 'RESOLVED'

export type PredictionPlayer = {
  nickname: string | null
  assignedRace: AssignedRace | null
}

export type PredictionMatch = {
  matchId: number
  state: PredictionState
  raceComposition: RaceComposition | null
  seriesGameNumber: number | null
  createdAt: string
  closesAt: string | null
  homePlayers: PredictionPlayer[]
  awayPlayers: PredictionPlayer[]
  myPick: TeamSide | null
  ownMatch: boolean
  homePicks: number | null
  awayPicks: number | null
  // Who picked each side, by nickname (null: no nickname). Null while picks are still taken.
  homePickers: (string | null)[] | null
  awayPickers: (string | null)[] | null
  winnerTeam: TeamSide | null
  hit: boolean | null
  pointsExcluded: boolean
  // The nickname of whoever set the match up; null when unknown.
  createdByNickname: string | null
  // The viewer set it up, so they may call it off while it waits for its result.
  createdByMe: boolean
}

// A balanced 3v3 match the player played, whose result they confirm for a point.
export type MatchConfirmation = {
  matchId: number
  raceComposition: RaceComposition | null
  seriesGameNumber: number | null
  resultRecordedAt: string
  confirmDeadline: string
  homePlayers: PredictionPlayer[]
  awayPlayers: PredictionPlayer[]
  winnerTeam: TeamSide | null
  myTeam: TeamSide | null
  confirmed: boolean
}

export type MatchConfirmationList = {
  matches: MatchConfirmation[]
  confirmedToday: number
  dailyCap: number
  points: number
  windowHours: number
}

export type PredictionBoard = {
  now: string
  windowMinutes: number
  open: PredictionMatch[]
  closed: PredictionMatch[]
  history: PredictionMatch[]
  stats: {
    resolved: number
    hits: number
  }
}
