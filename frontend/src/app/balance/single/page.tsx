'use client'

import {
  type CSSProperties,
  type ClipboardEvent as ReactClipboardEvent,
  type DragEvent as ReactDragEvent,
  type KeyboardEvent as ReactKeyboardEvent,
  type MouseEvent as ReactMouseEvent,
  useEffect,
  useMemo,
  useRef,
  useState,
} from 'react'
import { useRouter } from 'next/navigation'
import { useAdminAuth } from '@/lib/admin-auth'
import { BalanceModeSwitch } from '@/components/balance-mode-switch'
import {
  apiClient,
  isApiConflictError,
  isApiForbiddenError,
  isApiNotFoundError,
  isApiUnauthorizedError,
} from '@/lib/api'
import { Alert, AlertContent, AlertDescription, AlertIcon, AlertTitle } from '@/components/ui/alert'
import { LoadingIndicator } from '@/components/ui/loading-indicator'
import { copyTextWithFallback } from '@/lib/clipboard'
import { t } from '@/lib/i18n'
import { formatPercent } from '@/lib/percent'
import { useMmrVisibility } from '@/lib/mmr-visibility'
import { recallPageState, rememberPageState } from '@/lib/page-memory'
import { findUniquePlayerByNicknamePrefix } from '@/lib/player-autocomplete'
import { getRaceCompositionOptions, normalizeRaceComposition } from '@/lib/race-composition'
import { ASSIGNED_RACES, composeTeamRaces, normalizeAssignedRace } from '@/lib/participant-races'
import { unassignedNicknames } from '@/lib/unassigned-players'
import type {
  AssignedRace,
  BalancePlayerInput,
  BalancePlayerOption,
  BalanceResponse,
  MatchResultResponse,
  RaceComposition,
  TeamSide,
} from '@/types/api'

const TEMP_GROUP_ID = 1
const MAX_SLOT_COUNT = 6
const LEGACY_BALANCE_STATE_STORAGE_KEY = 'balancify.balance.state.v2'
const BALANCE_STATE_STORAGE_KEY = 'balancify.balance.state.v3'
const winnerTeamOptions: TeamSide[] = ['HOME', 'AWAY']
type WinnerTeamSelection = '' | TeamSide
const teamSizeOptions = [
  { value: 3 as const, labelKey: 'balance.mode.threeVsThree' },
  { value: 2 as const, labelKey: 'balance.mode.twoVsTwo' },
]

type SupportedTeamSize = 2 | 3

type PersistedBalanceState = {
  teamSize: SupportedTeamSize
  raceComposition: RaceComposition | null
}

const BALANCE_MEMORY_KEY = 'balance'

// What the page holds while the member visits another menu (lib/page-memory: in memory only).
type BalancePageMemory = {
  teamSize: SupportedTeamSize
  raceComposition: RaceComposition | null
  slots: Array<number | null>
  slotInputs: string[]
  result: BalanceResponse | null
  actualTeamRaces: Record<TeamSide, Array<AssignedRace | null>>
  resultMatchId: string
  resultWinnerTeam: WinnerTeamSelection
}

function formatTeamLabel(team: TeamSide | string): string {
  return team === 'HOME'
    ? t('results.team.home')
    : team === 'AWAY'
      ? t('results.team.away')
      : team
}

function formatAssignedRace(assignedRace?: string): string {
  if (!assignedRace) {
    return ''
  }
  return ` · ${assignedRace}`
}

function formatPlayerForChat(player: BalancePlayerInput): string {
  return `${player.name}${player.assignedRace ? `(${player.assignedRace})` : ''}`
}

function formatBalanceChatText(result: BalanceResponse): string {
  const homeTeam = result.homeTeam.map(formatPlayerForChat).join(', ')
  const awayTeam = result.awayTeam.map(formatPlayerForChat).join(', ')
  const homeWinRate =
    typeof result.expectedHomeWinRate === 'number'
      ? formatPercent(result.expectedHomeWinRate)
      : '-'

  return `홈: ${homeTeam} / 어웨이: ${awayTeam} / 홈승률 ${homeWinRate}`
}

function resolveReadableApiErrorMessage(error: unknown): string | null {
  if (!(error instanceof Error)) {
    return null
  }

  const message = error.message.trim()
  if (
    message.length === 0 ||
    message.startsWith('{') ||
    message.startsWith('[') ||
    /^API request failed \(\d+\)$/.test(message)
  ) {
    return null
  }

  return message
}

function createEmptySlots(): Array<number | null> {
  return Array.from({ length: MAX_SLOT_COUNT }, () => null)
}

function createEmptySlotInputs(): string[] {
  return Array.from({ length: MAX_SLOT_COUNT }, () => '')
}

function toPlayerLabel(player: BalancePlayerOption, showMmr: boolean): string {
  const mmrText =
    showMmr && typeof player.currentMmr === 'number'
      ? ` - ${player.currentMmr} MMR`
      : ''
  return `${player.nickname} (${player.race})${mmrText}${player.tier ? ` [${player.tier}]` : ''}`
}

function sanitizePersistedTeamSize(teamSize: unknown): SupportedTeamSize {
  return teamSize === 2 ? 2 : 3
}

function readPersistedBalanceState(): PersistedBalanceState | null {
  if (typeof window === 'undefined') {
    return null
  }

  try {
    // Previous versions stored player IDs and nickname input in localStorage.
    // Remove that legacy data instead of carrying personal data forward.
    window.localStorage.removeItem(LEGACY_BALANCE_STATE_STORAGE_KEY)
    const raw = window.localStorage.getItem(BALANCE_STATE_STORAGE_KEY)
    if (!raw) {
      return null
    }

    const parsed = JSON.parse(raw) as Record<string, unknown>
    return {
      teamSize: sanitizePersistedTeamSize(parsed.teamSize),
      raceComposition: normalizeRaceComposition(
        sanitizePersistedTeamSize(parsed.teamSize),
        typeof parsed.raceComposition === 'string' ? parsed.raceComposition : null
      ),
    }
  } catch {
    return null
  }
}

export default function BalancePage() {
  const router = useRouter()
  const { isSuperAdmin, isLoggedIn, canViewMmr } = useAdminAuth()
  const { mmrVisible } = useMmrVisibility()
  const showMmr = canViewMmr && mmrVisible
  // Coming back from another menu, the page picks up where it was left.
  const [recalled] = useState<BalancePageMemory | null>(() => recallPageState<BalancePageMemory>(BALANCE_MEMORY_KEY))
  const [players, setPlayers] = useState<BalancePlayerOption[]>([])
  const [teamSize, setTeamSize] = useState<SupportedTeamSize>(recalled?.teamSize ?? 3)
  const [raceComposition, setRaceComposition] = useState<RaceComposition | null>(recalled?.raceComposition ?? null)
  const [slots, setSlots] = useState<Array<number | null>>(() => recalled?.slots ?? createEmptySlots())
  const [slotInputs, setSlotInputs] = useState<string[]>(() => recalled?.slotInputs ?? createEmptySlotInputs())
  const [playersLoading, setPlayersLoading] = useState<boolean>(true)
  const [playersError, setPlayersError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState<boolean>(false)
  const [submitError, setSubmitError] = useState<string | null>(null)
  const [result, setResult] = useState<BalanceResponse | null>(recalled?.result ?? null)
  const [actualTeamRaces, setActualTeamRaces] = useState<Record<TeamSide, Array<AssignedRace | null>>>(
    () => recalled?.actualTeamRaces ?? { HOME: [], AWAY: [] },
  )
  const [resultMatchId, setResultMatchId] = useState<string>(recalled?.resultMatchId ?? '')
  const [resultWinnerTeam, setResultWinnerTeam] = useState<WinnerTeamSelection>(recalled?.resultWinnerTeam ?? '')
  const [resultSubmitting, setResultSubmitting] = useState<boolean>(false)
  const [resultSubmitError, setResultSubmitError] = useState<string | null>(null)
  const [resultSubmitSuccess, setResultSubmitSuccess] = useState<MatchResultResponse | null>(null)
  const [matchCreateMessage, setMatchCreateMessage] = useState<string | null>(null)
  const [matchConfirming, setMatchConfirming] = useState<boolean>(false)
  const [matchCancelling, setMatchCancelling] = useState<boolean>(false)
  const [copyStatus, setCopyStatus] = useState<'idle' | 'copied' | 'failed'>('idle')
  const [persistedReady, setPersistedReady] = useState<boolean>(false)
  const slotInputRefs = useRef<Array<HTMLInputElement | null>>([])

  const requiredPlayerCount = teamSize * 2
  const balanceChatText = useMemo(() => (result ? formatBalanceChatText(result) : ''), [result])

  useEffect(() => {
    let active = true

    const loadPlayers = async () => {
      setPlayersLoading(true)
      setPlayersError(null)

      try {
        const apiPlayers = await apiClient.getGroupPlayers(TEMP_GROUP_ID)

        if (!active) {
          return
        }

        const nextPlayers = apiPlayers
          .map((player) => ({
            id: player.id,
            nickname: player.nickname,
            race: player.race,
            currentMmr: player.currentMmr,
            tier: player.liveTier ?? player.tier,
          }))
          .sort((a, b) => {
            if (!showMmr) {
              return a.nickname.localeCompare(b.nickname, 'ko-KR')
            }

            const aMmr = typeof a.currentMmr === 'number' ? a.currentMmr : -1
            const bMmr = typeof b.currentMmr === 'number' ? b.currentMmr : -1
            if (bMmr !== aMmr) {
              return bMmr - aMmr
            }

            return a.nickname.localeCompare(b.nickname, 'ko-KR')
          })

        setPlayers(nextPlayers)
      } catch {
        if (!active) {
          return
        }

        setPlayersError(t('balance.loadError'))
        setPlayers([])
      } finally {
        if (active) {
          setPlayersLoading(false)
        }
      }
    }

    void loadPlayers()

    return () => {
      active = false
    }
  }, [showMmr])

  useEffect(() => {
    if (playersLoading || players.length === 0) {
      return
    }

    const validPlayerIds = new Set(players.map((player) => player.id))
    setSlots((prev) => prev.map((id) => (id !== null && validPlayerIds.has(id) ? id : null)))
  }, [players, playersLoading])

  useEffect(() => {
    // What the page was left with wins over the stored mode: the players and the balance go with it.
    const persisted = recalled ? null : readPersistedBalanceState()
    if (persisted) {
      setTeamSize(persisted.teamSize)
      setRaceComposition(persisted.raceComposition)
    }
    setPersistedReady(true)
  }, [recalled])

  useEffect(() => {
    rememberPageState<BalancePageMemory>(BALANCE_MEMORY_KEY, {
      teamSize,
      raceComposition,
      slots,
      slotInputs,
      result,
      actualTeamRaces,
      resultMatchId,
      resultWinnerTeam,
    })
  }, [teamSize, raceComposition, slots, slotInputs, result, actualTeamRaces, resultMatchId, resultWinnerTeam])

  useEffect(() => {
    if (!persistedReady || typeof window === 'undefined') {
      return
    }

    const payload: PersistedBalanceState = {
      teamSize,
      raceComposition,
    }

    try {
      window.localStorage.setItem(BALANCE_STATE_STORAGE_KEY, JSON.stringify(payload))
    } catch {
      return
    }
  }, [teamSize, raceComposition, persistedReady])

  useEffect(() => {
    setCopyStatus('idle')
  }, [balanceChatText])

  useEffect(() => {
    if (copyStatus === 'idle') {
      return
    }

    const timeoutId = window.setTimeout(() => setCopyStatus('idle'), 2000)
    return () => window.clearTimeout(timeoutId)
  }, [copyStatus])

  const activeSlotIndexes = useMemo(
    () => Array.from({ length: requiredPlayerCount }, (_, index) => index),
    [requiredPlayerCount]
  )

  const selectedPlayers = useMemo(
    () =>
      slots
        .slice(0, requiredPlayerCount)
        .map((selectedId) => players.find((player) => player.id === selectedId))
        .filter((player): player is BalancePlayerOption => player !== undefined),
    [players, requiredPlayerCount, slots]
  )

  const selectedIds = useMemo(
    () => new Set(slots.slice(0, requiredPlayerCount).filter((value): value is number => value !== null)),
    [requiredPlayerCount, slots]
  )

  const allSelected = selectedPlayers.length === requiredPlayerCount
  const hasDuplicates = selectedIds.size !== selectedPlayers.length
  const canSubmit =
    !playersLoading &&
    !submitting &&
    players.length > 0 &&
    allSelected &&
    !hasDuplicates &&
    raceComposition !== null
  const handleActualRaceChange = (team: TeamSide, index: number, value: string) => {
    setActualTeamRaces((previous) => {
      const nextTeam = [...previous[team]]
      nextTeam[index] = normalizeAssignedRace(value)
      return { ...previous, [team]: nextTeam }
    })
  }

  const hasGeneratedMatchId = Number.isFinite(Number(resultMatchId)) && Number(resultMatchId) > 0
  // Players whose tier is still to be set (배정 필요): these teams can be played but not recorded.
  const unassignedInResult = useMemo(
    () =>
      result
        ? unassignedNicknames([...result.homeTeam, ...result.awayTeam].map((player) => player.playerId), players)
        : [],
    [players, result]
  )
  const canCreateMatchFromResult = result !== null && unassignedInResult.length === 0
  const actualRaceError =
    result !== null &&
    raceComposition !== null &&
    (composeTeamRaces(actualTeamRaces.HOME) !== raceComposition ||
      composeTeamRaces(actualTeamRaces.AWAY) !== raceComposition)
      ? t('balance.quickResult.actualRaces.mismatch', { composition: raceComposition })
      : null
  const canSubmitQuickResult =
    isLoggedIn &&
    (hasGeneratedMatchId || canCreateMatchFromResult) &&
    (resultWinnerTeam === 'HOME' || resultWinnerTeam === 'AWAY') &&
    actualRaceError === null &&
    unassignedInResult.length === 0 &&
    !resultSubmitting
  const protectedMmrStyle: CSSProperties | undefined = showMmr
    ? {
        WebkitTouchCallout: 'none',
        WebkitUserSelect: 'none',
        userSelect: 'none',
      }
    : undefined
  const handleProtectedClipboard = (event: ReactClipboardEvent<HTMLElement>) => {
    if (!showMmr) {
      return
    }
    event.preventDefault()
  }
  const handleProtectedContextMenu = (event: ReactMouseEvent<HTMLElement>) => {
    if (!showMmr) {
      return
    }
    event.preventDefault()
  }
  const handleProtectedDragStart = (event: ReactDragEvent<HTMLElement>) => {
    if (!showMmr) {
      return
    }
    event.preventDefault()
  }
  const handleProtectedKeyDown = (event: ReactKeyboardEvent<HTMLElement>) => {
    if (!showMmr) {
      return
    }
    if ((event.ctrlKey || event.metaKey) && ['c', 'x'].includes(event.key.toLowerCase())) {
      event.preventDefault()
    }
  }

  const totalSelectedMmr = selectedPlayers.reduce(
    (sum, player) => sum + (typeof player.currentMmr === 'number' ? player.currentMmr : 0),
    0
  )
  const clearSelectionAndResult = (nextTeamSize: SupportedTeamSize | null = null) => {
    if (nextTeamSize !== null) {
      setTeamSize(nextTeamSize)
    }
    setRaceComposition(null)
    setSlots(createEmptySlots())
    setSlotInputs(createEmptySlotInputs())
    setSubmitError(null)
    setResult(null)
    setResultMatchId('')
    setResultWinnerTeam('')
    setMatchCreateMessage(null)
    setResultSubmitError(null)
    setResultSubmitSuccess(null)
    setCopyStatus('idle')
  }

  const handleTeamSizeChange = (nextTeamSize: SupportedTeamSize) => {
    if (nextTeamSize === teamSize) {
      return
    }
    clearSelectionAndResult(nextTeamSize)
  }

  const handleRaceCompositionChange = (value: string) => {
    setRaceComposition(normalizeRaceComposition(teamSize, value))
    setResult(null)
    setResultMatchId('')
    setResultWinnerTeam('')
    setMatchCreateMessage(null)
    setResultSubmitError(null)
    setResultSubmitSuccess(null)
    setCopyStatus('idle')
  }

  const handleSlotInputChange = (index: number, value: string) => {
    const input = value.trim()
    const normalizedInput = input.toLowerCase()

    const matchedPlayer =
      input.length === 0
        ? null
        : players.find((player) => player.nickname.toLowerCase() === normalizedInput) ??
          players.find((player) => toPlayerLabel(player, showMmr).toLowerCase() === normalizedInput) ??
          players.find((player) => toPlayerLabel(player, true).toLowerCase() === normalizedInput) ??
          null

    setSlots((prev) => {
      const next = [...prev]
      next[index] = matchedPlayer?.id ?? null
      return next
    })
    setSlotInputs((prev) => {
      const next = [...prev]
      next[index] = value
      return next
    })
    setSubmitError(null)
  }

  const handleSlotAutocomplete = (index: number): boolean => {
    const matchedPlayer = findUniquePlayerByNicknamePrefix(players, slotInputs[index] ?? '')
    if (!matchedPlayer) {
      return false
    }

    setSlots((prev) => {
      const next = [...prev]
      next[index] = matchedPlayer.id
      return next
    })
    setSlotInputs((prev) => {
      const next = [...prev]
      next[index] = matchedPlayer.nickname
      return next
    })
    setSubmitError(null)

    window.requestAnimationFrame(() => {
      const nextInput = slotInputRefs.current[index + 1]
      if (!nextInput) {
        return
      }
      nextInput.focus()
      nextInput.select()
    })

    return true
  }

  const handleGenerate = async () => {
    setSubmitError(null)
    setResult(null)
    setResultMatchId('')
    setResultWinnerTeam('')
    setMatchCreateMessage(null)
    setResultSubmitError(null)
    setResultSubmitSuccess(null)
    setCopyStatus('idle')

    if (!allSelected || hasDuplicates) {
      setSubmitError(t('balance.validation.needExact', { count: requiredPlayerCount }))
      return
    }
    if (!raceComposition) {
      setSubmitError(t('balance.validation.raceCompositionRequired'))
      return
    }

    setSubmitting(true)
    try {
      const selectedPlayerIds = selectedPlayers.map((player) => player.id)
      const response = await apiClient.balanceMatch({
        groupId: TEMP_GROUP_ID,
        playerIds: selectedPlayerIds,
        teamSize,
        raceComposition,
      })
      setResult(response)
      // The races actually played start from the ones assigned; set here, not in an effect, so a
      // balance the page comes back to keeps the races already picked for it.
      setActualTeamRaces({
        HOME: response.homeTeam.map((player) => normalizeAssignedRace(player.assignedRace)),
        AWAY: response.awayTeam.map((player) => normalizeAssignedRace(player.assignedRace)),
      })
    } catch (error) {
      if (error instanceof Error && error.message.trim().length > 0) {
        setSubmitError(error.message)
      } else {
        setSubmitError(t('balance.validation.generateFailed'))
      }
    } finally {
      setSubmitting(false)
    }
  }

  const handleCopyBalanceChatText = async () => {
    if (!balanceChatText) {
      return
    }

    try {
      await copyTextWithFallback(balanceChatText)
      setCopyStatus('copied')
    } catch {
      setCopyStatus('failed')
    }
  }

  // resultFollows: the match is saved only because its result is being entered now.
  const createMatchFromResult = async (
    balanceResult: BalanceResponse,
    resultFollows = false,
  ): Promise<number | null> => {
    const homePlayerIds = balanceResult.homeTeam
      .map((player) => player.playerId)
      .filter((playerId): playerId is number => typeof playerId === 'number' && Number.isFinite(playerId))
    const awayPlayerIds = balanceResult.awayTeam
      .map((player) => player.playerId)
      .filter((playerId): playerId is number => typeof playerId === 'number' && Number.isFinite(playerId))

    if (homePlayerIds.length !== balanceResult.teamSize || awayPlayerIds.length !== balanceResult.teamSize) {
      setResultMatchId('')
      setMatchCreateMessage(t('balance.quickResult.matchCreateMissingPlayers'))
      return null
    }
    if (!raceComposition) {
      setResultMatchId('')
      setMatchCreateMessage(t('balance.validation.raceCompositionRequired'))
      return null
    }

    try {
      const created = await apiClient.createGroupMatch(TEMP_GROUP_ID, {
        homePlayerIds,
        awayPlayerIds,
        teamSize: balanceResult.teamSize,
        raceComposition,
        resultFollows,
      })

      const confirmationStatus = created.confirmationStatus
      if (confirmationStatus === 'DUPLICATE_REJECTED') {
        setResultMatchId('')
        setMatchCreateMessage(
          created.message && created.message.trim().length > 0
            ? created.message
            : t('balance.quickResult.matchDuplicateRejected')
        )
        return null
      }

      if (
        (confirmationStatus === 'CREATED' || confirmationStatus === 'REUSED_EXISTING') &&
        typeof created.matchId === 'number' &&
        Number.isFinite(created.matchId) &&
        created.matchId > 0
      ) {
        setResultMatchId(String(created.matchId))
        setMatchCreateMessage(
          confirmationStatus === 'REUSED_EXISTING'
            ? isSuperAdmin
              ? t('balance.quickResult.matchReused', { matchId: created.matchId })
              : t('balance.quickResult.matchReusedGeneric')
            : isSuperAdmin
              ? t('balance.quickResult.matchCreated', { matchId: created.matchId })
              : t('balance.quickResult.matchCreatedGeneric')
        )
        return created.matchId
      }

      setResultMatchId('')
      setMatchCreateMessage(t('balance.quickResult.matchCreateFailed'))
      return null
    } catch (createError) {
      setResultMatchId('')
      if (isApiForbiddenError(createError)) {
        setMatchCreateMessage(t('balance.quickResult.matchCreateForbidden'))
      } else {
        const readableMessage = resolveReadableApiErrorMessage(createError)
        setMatchCreateMessage(readableMessage ?? t('balance.quickResult.matchCreateFailed'))
      }
      return null
    }
  }

  // Setting the match up before it is played opens predictions on it; the result is entered later.
  const handleConfirmMatch = async () => {
    if (!result || hasGeneratedMatchId) {
      return
    }
    setMatchConfirming(true)
    try {
      await createMatchFromResult(result)
    } finally {
      setMatchConfirming(false)
    }
  }

  // A player drops out after the match was set up: the match and its predictions are called off.
  const handleCancelMatch = async () => {
    const matchId = Number(resultMatchId)
    if (!hasGeneratedMatchId || !window.confirm(t('balance.quickResult.cancelMatchConfirm'))) {
      return
    }
    setMatchCancelling(true)
    setResultSubmitError(null)
    try {
      await apiClient.cancelMatch(matchId)
      setResultMatchId('')
      setMatchCreateMessage(t('balance.quickResult.matchCancelled'))
    } catch (error) {
      if (isApiNotFoundError(error)) {
        // Someone else called it off already; the balance can be set up again.
        setResultMatchId('')
        setMatchCreateMessage(t('balance.quickResult.matchCancelled'))
      } else if (isApiConflictError(error)) {
        setMatchCreateMessage(t('balance.quickResult.cancelMatchConflict'))
      } else if (isApiForbiddenError(error)) {
        // The same match had been set up by someone else, and confirming it here found theirs.
        setMatchCreateMessage(t('balance.quickResult.cancelMatchNotYours'))
      } else {
        setMatchCreateMessage(t('balance.quickResult.cancelMatchFailed'))
      }
    } finally {
      setMatchCancelling(false)
    }
  }

  const handleSubmitResult = async () => {
    setResultSubmitError(null)
    setResultSubmitSuccess(null)
    setMatchCreateMessage(null)

    if (!isLoggedIn) {
      setResultSubmitError(t('common.adminLoginRequired'))
      return
    }

    if (!result) {
      setResultSubmitError(t('balance.quickResult.matchNotReady'))
      return
    }

    if (resultWinnerTeam !== 'HOME' && resultWinnerTeam !== 'AWAY') {
      setResultSubmitError(t('balance.quickResult.winnerRequired'))
      return
    }
    if (!raceComposition) {
      setResultSubmitError(t('balance.validation.raceCompositionRequired'))
      return
    }
    if (actualRaceError) {
      setResultSubmitError(actualRaceError)
      return
    }

    const winningTeamPlayers = resultWinnerTeam === 'HOME' ? result.homeTeam : result.awayTeam
    const winningTeamNames = winningTeamPlayers.map((player) => player.name).join(', ')
    const confirmed = window.confirm(
      t('balance.quickResult.confirmWinner', { players: winningTeamNames })
    )
    if (!confirmed) {
      return
    }

    setResultSubmitting(true)
    try {
      let parsedMatchId = Number(resultMatchId)
      if (!Number.isFinite(parsedMatchId) || parsedMatchId <= 0) {
        const createdMatchId = await createMatchFromResult(result, true)
        if (!createdMatchId) {
          return
        }
        parsedMatchId = createdMatchId
      }

      const participantRaces = winnerTeamOptions.flatMap((team) =>
        (team === 'HOME' ? result.homeTeam : result.awayTeam).flatMap((player, index) => {
          const race = actualTeamRaces[team][index]
          return typeof player.playerId === 'number' && race ? [{ playerId: player.playerId, race }] : []
        }),
      )
      const response = await apiClient.submitMatchResult(parsedMatchId, {
        winnerTeam: resultWinnerTeam,
        participantRaces,
      })
      setResultSubmitSuccess(response)
      // The match is done: coming back, the page keeps the players but not this balance.
      rememberPageState<BalancePageMemory>(BALANCE_MEMORY_KEY, {
        teamSize,
        raceComposition,
        slots,
        slotInputs,
        result: null,
        actualTeamRaces: { HOME: [], AWAY: [] },
        resultMatchId: '',
        resultWinnerTeam: '',
      })
      if (isSuperAdmin) {
        router.push(
          `/results?matchId=${response.matchId}&winnerTeam=${response.winnerTeam}&from=balance`
        )
      } else {
        router.push('/results?from=balance')
      }
    } catch (error) {
      if (isApiConflictError(error)) {
        // The backend says which conflict it is: a result already entered, or the same game entered twice.
        setResultSubmitError(
          error instanceof Error && /[가-힣]/.test(error.message)
            ? error.message
            : t('balance.quickResult.submitConflict'),
        )
      } else if (isApiUnauthorizedError(error)) {
        setResultSubmitError(t('common.adminLoginRequired'))
      } else if (isApiForbiddenError(error)) {
        setResultSubmitError(t('common.permissionDenied'))
      } else {
        setResultSubmitError(t('results.form.submitFailure'))
      }
    } finally {
      setResultSubmitting(false)
    }
  }

  return (
    <section className="space-y-6">
      <BalanceModeSwitch current="single" />
      {playersError && (
        <Alert variant="destructive" appearance="light">
          <AlertIcon icon="destructive">!</AlertIcon>
          <AlertContent>
            <AlertTitle>{t('common.errorPrefix')}</AlertTitle>
            <AlertDescription>{playersError}</AlertDescription>
          </AlertContent>
        </Alert>
      )}

      <div className="grid gap-4 xl:grid-cols-3">
      <article className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900 xl:col-span-2">
          <div className="space-y-3">
            <div className="flex items-center justify-between">
            <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">
                {t('balance.selection.title', { count: requiredPlayerCount })}
              </h3>
              <button
                type="button"
                onClick={() => clearSelectionAndResult()}
              className="rounded-lg border border-slate-200 px-3 py-1.5 text-xs font-medium text-slate-600 transition-colors hover:bg-slate-50 hover:text-slate-900 dark:border-slate-600 dark:text-slate-300 dark:hover:bg-slate-800 dark:hover:text-white"
              >
                {t('balance.selection.reset')}
              </button>
            </div>

            <div className="space-y-2">
            <p className="text-xs font-semibold text-slate-700 dark:text-slate-300">{t('balance.mode.title')}</p>
              <div className="grid gap-2 sm:grid-cols-2">
                {teamSizeOptions.map((option) => {
                  const selected = teamSize === option.value
                  return (
                    <button
                      key={option.value}
                      type="button"
                      onClick={() => handleTeamSizeChange(option.value)}
                      className={`rounded-lg border px-3 py-2 text-left transition-colors ${
                        selected
                      ? 'border-indigo-500 bg-indigo-50 text-indigo-900 dark:border-indigo-400 dark:bg-indigo-950/40 dark:text-indigo-200'
                      : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-300 dark:hover:bg-slate-800'
                      }`}
                    >
                      <span className="text-sm font-semibold">{t(option.labelKey)}</span>
                    </button>
                  )
                })}
              </div>
            </div>

            <label className="space-y-1 text-xs font-medium text-slate-500 dark:text-slate-400">
              {t('balance.raceComposition.label')}
              <select
                value={raceComposition ?? ''}
                onChange={(event) => handleRaceCompositionChange(event.target.value)}
                className="mt-1 w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm text-slate-800 outline-hidden transition focus:border-slate-400 focus:ring-2 focus:ring-slate-200 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-100 dark:focus:border-slate-500 dark:focus:ring-slate-700"
              >
                <option value="">{t('balance.raceComposition.placeholder')}</option>
                {getRaceCompositionOptions(teamSize).map((option) => (
                  <option key={option} value={option}>
                    {option}
                  </option>
                ))}
              </select>
            </label>
          </div>

          {playersLoading ? (
            <LoadingIndicator className="mt-4" label={t('common.loading')} />
          ) : (
            <div className="mt-4 grid gap-3 sm:grid-cols-2">
              {activeSlotIndexes.map((index) => {
                const activeSlots = slots.slice(0, requiredPlayerCount)
                const unavailableIds = new Set(
                  activeSlots.filter(
                    (slotId, slotIndex): slotId is number => slotId !== null && slotIndex !== index
                  )
                )
                const selectedId = slots[index]
                const inputMatchedPlayer =
                  selectedId === null
                    ? null
                    : players.find((player) => player.id === selectedId) ?? null
                const isDuplicateSelection =
                  inputMatchedPlayer !== null && unavailableIds.has(inputMatchedPlayer.id)

                return (
                  <label
                    key={`slot-${index}`}
                  className="space-y-1 text-xs font-medium text-slate-500 dark:text-slate-400"
                  >
                    {t('balance.selection.slot', { index: index + 1 })}
                    <input
                      ref={(element) => {
                        slotInputRefs.current[index] = element
                      }}
                      value={slotInputs[index]}
                      onChange={(event) => handleSlotInputChange(index, event.target.value)}
                      onKeyDown={(event) => {
                        if (event.key === 'Tab' && !event.shiftKey && handleSlotAutocomplete(index)) {
                          event.preventDefault()
                        }
                      }}
                    className="mt-1 w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm text-slate-800 outline-hidden transition focus:border-slate-400 focus:ring-2 focus:ring-slate-200 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-100 dark:focus:border-slate-500 dark:focus:ring-slate-700"
                      placeholder={t('balance.selection.placeholder')}
                    />
                    {inputMatchedPlayer && (
                    <p className="text-[11px] text-slate-500 dark:text-slate-400">{toPlayerLabel(inputMatchedPlayer, showMmr)}</p>
                    )}
                    {isDuplicateSelection && (
                    <p role="alert" className="text-[11px] text-rose-700 dark:text-rose-300">{t('balance.validation.duplicate')}</p>
                    )}
                  </label>
                )
              })}
            </div>
          )}
        </article>

        <article
          className={`rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900 ${
            showMmr ? 'select-none' : ''
          }`}
          onCopy={handleProtectedClipboard}
          onCut={handleProtectedClipboard}
          onContextMenu={handleProtectedContextMenu}
          onDragStart={handleProtectedDragStart}
          onKeyDown={handleProtectedKeyDown}
          style={protectedMmrStyle}
        >
          <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('balance.summary.title')}</h3>
          <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">
            {t('balance.summary.selectedCount', {
              count: selectedPlayers.length,
              required: requiredPlayerCount,
            })}
          </p>

          <ul className="mt-3 space-y-2">
            {selectedPlayers.map((player) => (
              <li
                key={`summary-${player.id}`}
                  className="flex items-center justify-between rounded-lg border border-slate-200 px-3 py-2 text-sm dark:border-slate-700"
              >
                  <span className="font-medium text-slate-800 dark:text-slate-200">
                  {player.nickname} ({player.race})
                </span>
                {showMmr && (
                  <span className="text-slate-600 dark:text-slate-400">
                    {typeof player.currentMmr === 'number' ? player.currentMmr : '-'}
                  </span>
                )}
              </li>
            ))}
            {selectedPlayers.length === 0 && (
              <li className="rounded-lg border border-dashed border-slate-200 px-3 py-6 text-center text-sm text-slate-500 dark:border-slate-700 dark:text-slate-400">
                {t('balance.summary.empty')}
              </li>
            )}
          </ul>

          {showMmr && (
            <div className="mt-4 rounded-lg bg-slate-50 px-3 py-2 text-sm text-slate-700 dark:bg-slate-800 dark:text-slate-200">
              {t('balance.summary.totalMmr')}: <span className="font-semibold">{totalSelectedMmr}</span>
            </div>
          )}

          <button
            type="button"
            onClick={handleGenerate}
            disabled={!canSubmit}
            className="mt-4 w-full rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-slate-800 disabled:cursor-not-allowed disabled:bg-slate-300 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white dark:disabled:bg-slate-700 dark:disabled:text-slate-400"
          >
            {submitting ? t('balance.summary.submitting') : t('balance.summary.submit')}
          </button>

          {unassignedInResult.length > 0 && (
            <p className="mt-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-800 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200">
              {t('balance.quickResult.unassignedBlocked', { players: unassignedInResult.join(', ') })}
            </p>
          )}
          {/* Right under the balance button, so setting the match up needs no scrolling. */}
          {canCreateMatchFromResult && !hasGeneratedMatchId && (
            <div className="mt-2 space-y-1">
              <button
                type="button"
                onClick={() => void handleConfirmMatch()}
                disabled={matchConfirming || resultSubmitting}
                className="w-full rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-indigo-500 disabled:cursor-not-allowed disabled:opacity-60"
              >
                {matchConfirming ? t('balance.quickResult.confirmingMatch') : t('balance.quickResult.confirmMatch')}
              </button>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">{t('balance.quickResult.confirmMatchHint')}</p>
            </div>
          )}
          {hasGeneratedMatchId && !resultSubmitSuccess && (
            <div className="mt-2 space-y-1">
              <p className="rounded-lg border border-indigo-200 bg-indigo-50 px-3 py-2 text-xs font-medium text-indigo-900 dark:border-indigo-800 dark:bg-indigo-950/40 dark:text-indigo-200">
                {t('balance.quickResult.matchConfirmed')}
              </p>
              <button
                type="button"
                onClick={() => void handleCancelMatch()}
                disabled={matchCancelling || resultSubmitting}
                className="w-full rounded-lg border border-rose-300 px-4 py-2 text-sm font-medium text-rose-700 transition-colors hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-60 dark:border-rose-800 dark:text-rose-300 dark:hover:bg-rose-950/40"
              >
                {matchCancelling ? t('balance.quickResult.cancellingMatch') : t('balance.quickResult.cancelMatch')}
              </button>
              <p className="text-[11px] text-slate-500 dark:text-slate-400">{t('balance.quickResult.cancelMatchHint')}</p>
            </div>
          )}
          {matchCreateMessage && (
            <p className="mt-2 rounded-lg border border-slate-200 bg-slate-50 px-3 py-2 text-xs text-slate-700 dark:border-slate-700 dark:bg-slate-800 dark:text-slate-200">
              {matchCreateMessage}
            </p>
          )}

          {!allSelected && !playersLoading && (
            <p className="mt-2 text-xs text-amber-700 dark:text-amber-300">
              {t('balance.validation.needExact', { count: requiredPlayerCount })}
            </p>
          )}
          {!playersLoading && players.length === 0 && (
            <p role="alert" className="mt-2 text-xs text-rose-700 dark:text-rose-300">{t('balance.validation.noPlayers')}</p>
          )}
          {hasDuplicates && (
            <p role="alert" className="mt-2 text-xs text-rose-700 dark:text-rose-300">{t('balance.validation.duplicate')}</p>
          )}
          {!raceComposition && (
            <p role="alert" className="mt-2 text-xs text-rose-700 dark:text-rose-300">
              {t('balance.validation.raceCompositionRequired')}
            </p>
          )}
          {submitError && (
            <Alert variant="destructive" appearance="light" size="sm" className="mt-2">
              <AlertIcon icon="destructive">!</AlertIcon>
              <AlertContent>
                <AlertDescription>{submitError}</AlertDescription>
              </AlertContent>
            </Alert>
          )}
        </article>
      </div>

      {result && (
        <>
          <div className="flex flex-wrap items-center justify-end gap-2">
            {copyStatus === 'failed' && (
            <p role="alert" className="text-xs text-rose-700 dark:text-rose-300">{t('balance.copy.failed')}</p>
            )}
            <button
              type="button"
              onClick={handleCopyBalanceChatText}
              aria-label={t('balance.copy.ariaLabel')}
            className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-slate-800 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white"
            >
              {copyStatus === 'copied' ? t('balance.copy.copiedButton') : t('balance.copy.button')}
            </button>
          </div>

          <section className="grid gap-4 lg:grid-cols-2">
            <article
            className={`rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900 ${
                showMmr ? 'select-none' : ''
              }`}
              onCopy={handleProtectedClipboard}
              onCut={handleProtectedClipboard}
              onContextMenu={handleProtectedContextMenu}
              onDragStart={handleProtectedDragStart}
              onKeyDown={handleProtectedKeyDown}
              style={protectedMmrStyle}
            >
            <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('balance.result.homeTeam')}</h3>
            <ul className="mt-3 space-y-2">
              {result.homeTeam.map((player) => (
                <li
                  key={`home-${player.name}`}
                    className="flex items-center justify-between rounded-lg border border-slate-200 px-3 py-2 text-sm dark:border-slate-700"
                >
                    <span className="font-medium text-slate-800 dark:text-slate-200">
                    {player.name}
                    {formatAssignedRace(player.assignedRace)}
                  </span>
                  {showMmr && (
                    <span className="text-slate-600 dark:text-slate-400">
                      {typeof player.mmr === 'number' ? `${player.mmr} MMR` : '-'}
                    </span>
                  )}
                </li>
              ))}
            </ul>
            {showMmr && (
              <p className="mt-3 text-sm text-slate-700 dark:text-slate-300">
                {t('balance.result.homeMmr')}:{' '}
                <span className="font-semibold">{result.homeMmr ?? '-'}</span>
              </p>
            )}
          </article>

          <article
            className={`rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900 ${
              showMmr ? 'select-none' : ''
            }`}
            onCopy={handleProtectedClipboard}
            onCut={handleProtectedClipboard}
            onContextMenu={handleProtectedContextMenu}
            onDragStart={handleProtectedDragStart}
            onKeyDown={handleProtectedKeyDown}
            style={protectedMmrStyle}
          >
            <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('balance.result.awayTeam')}</h3>
            <ul className="mt-3 space-y-2">
              {result.awayTeam.map((player) => (
                <li
                  key={`away-${player.name}`}
                    className="flex items-center justify-between rounded-lg border border-slate-200 px-3 py-2 text-sm dark:border-slate-700"
                >
                    <span className="font-medium text-slate-800 dark:text-slate-200">
                    {player.name}
                    {formatAssignedRace(player.assignedRace)}
                  </span>
                  {showMmr && (
                    <span className="text-slate-600 dark:text-slate-400">
                      {typeof player.mmr === 'number' ? `${player.mmr} MMR` : '-'}
                    </span>
                  )}
                </li>
              ))}
            </ul>
            {showMmr && (
              <p className="mt-3 text-sm text-slate-700 dark:text-slate-300">
                {t('balance.result.awayMmr')}:{' '}
                <span className="font-semibold">{result.awayMmr ?? '-'}</span>
              </p>
            )}
          </article>

          <article
            className={`rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900 lg:col-span-2 ${
              showMmr ? 'select-none' : ''
            }`}
            onCopy={handleProtectedClipboard}
            onCut={handleProtectedClipboard}
            onContextMenu={handleProtectedContextMenu}
            onDragStart={handleProtectedDragStart}
            onKeyDown={handleProtectedKeyDown}
            style={protectedMmrStyle}
          >
            <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('balance.result.metricsTitle')}</h3>
            <div className={`mt-3 grid gap-3 ${showMmr ? 'sm:grid-cols-3' : 'sm:grid-cols-1'}`}>
              {showMmr && (
                <div className="rounded-lg bg-slate-50 px-3 py-2 text-sm text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                  {t('balance.result.mmrDiff')}:{' '}
                  <span className="font-semibold">{result.mmrDiff ?? '-'}</span>
                </div>
              )}
              <div className="rounded-lg bg-slate-50 px-3 py-2 text-sm text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                {t('balance.result.expectedHomeWinRate')}:{' '}
                <span className="font-semibold">
                  {typeof result.expectedHomeWinRate === 'number'
                    ? formatPercent(result.expectedHomeWinRate)
                    : '-'}
                </span>
              </div>
              {showMmr && (
              <div className="rounded-lg bg-slate-50 px-3 py-2 text-sm text-slate-700 dark:bg-slate-800 dark:text-slate-200">
                  {t('balance.result.averageTeamMmr')}:{' '}
                  <span className="font-semibold">
                    {typeof result.homeMmr === 'number' && typeof result.awayMmr === 'number'
                      ? Math.round((result.homeMmr + result.awayMmr) / 2)
                      : '-'}
                  </span>
                </div>
              )}
            </div>
          </article>
          </section>
        </>
      )}

      <article className="rounded-xl border border-slate-200 bg-white p-4 shadow-xs dark:border-slate-700 dark:bg-slate-900">
        <h3 className="text-sm font-semibold text-slate-900 dark:text-slate-100">{t('balance.quickResult.title')}</h3>
        <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">{t('balance.quickResult.description')}</p>
        <p className="mt-3 text-xs text-slate-600 dark:text-slate-300">
          {hasGeneratedMatchId
            ? isSuperAdmin
              ? t('balance.quickResult.autoMatchId', { matchId: resultMatchId })
              : t('balance.quickResult.autoMatchReady')
            : canCreateMatchFromResult
              ? t('balance.quickResult.matchWillBeCreatedOnSubmit')
              : unassignedInResult.length > 0
                ? t('balance.quickResult.unassignedBlocked', { players: unassignedInResult.join(', ') })
                : t('balance.quickResult.matchNotReady')}
        </p>
        {result && (
          <div className="mt-3 space-y-2">
            <p className="text-xs font-semibold text-slate-700 dark:text-slate-300">
              {t('balance.quickResult.actualRaces.title')}
            </p>
            <p className="text-xs text-slate-500 dark:text-slate-400">
              {t('balance.quickResult.actualRaces.description')}
            </p>
            <div className="grid gap-3 sm:grid-cols-2">
              {winnerTeamOptions.map((team) => (
                <div
                  key={`actual-races-${team}`}
                  className="rounded-lg border border-slate-200 px-3 py-2 dark:border-slate-700"
                >
                  <p className="text-xs font-medium text-slate-500 dark:text-slate-400">
                    {team === 'HOME' ? t('balance.result.homeTeam') : t('balance.result.awayTeam')}
                  </p>
                  <ul className="mt-1 space-y-1">
                    {(team === 'HOME' ? result.homeTeam : result.awayTeam).map((player, index) => {
                      const race = actualTeamRaces[team][index] ?? null
                      return (
                        <li
                          key={`actual-race-${team}-${player.name}`}
                          className="flex items-center justify-between gap-2 text-sm"
                        >
                          <span className="text-slate-800 dark:text-slate-200">{player.name}</span>
                          <select
                            value={race ?? ''}
                            onChange={(event) => handleActualRaceChange(team, index, event.target.value)}
                            disabled={resultSubmitting}
                            aria-label={t('balance.quickResult.actualRaces.raceAriaLabel', { nickname: player.name })}
                            className="rounded-md border border-slate-300 bg-white px-2 py-1 text-xs text-slate-800 outline-hidden focus:border-slate-400 focus:ring-1 focus:ring-slate-200 disabled:cursor-not-allowed disabled:opacity-60 dark:border-slate-600 dark:bg-slate-950 dark:text-slate-100 dark:focus:border-slate-500 dark:focus:ring-slate-700"
                          >
                            {race === null && (
                              <option value="" disabled>
                                -
                              </option>
                            )}
                            {ASSIGNED_RACES.map((option) => (
                              <option key={option} value={option}>
                                {option}
                              </option>
                            ))}
                          </select>
                        </li>
                      )
                    })}
                  </ul>
                </div>
              ))}
            </div>
            {actualRaceError && (
              <p role="alert" className="text-xs text-rose-600 dark:text-rose-300">{actualRaceError}</p>
            )}
          </div>
        )}
        <div className="mt-3 grid gap-3 md:grid-cols-1">
          <label className="space-y-1 text-xs font-medium text-slate-500 dark:text-slate-400">
            {t('results.form.winnerTeam')}
            <select
              value={resultWinnerTeam}
              onChange={(event) => setResultWinnerTeam(event.target.value as WinnerTeamSelection)}
              className="mt-1 w-full rounded-lg border border-slate-200 bg-white px-3 py-2 text-sm text-slate-800 outline-hidden transition focus:border-slate-400 focus:ring-2 focus:ring-slate-200 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-100 dark:focus:border-slate-500 dark:focus:ring-slate-700"
            >
              <option value="">{t('balance.quickResult.winnerPlaceholder')}</option>
              {winnerTeamOptions.map((team) => (
                <option key={team} value={team}>
                  {formatTeamLabel(team)}
                </option>
              ))}
            </select>
          </label>
        </div>

        <div className="mt-3 flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={handleSubmitResult}
            disabled={!canSubmitQuickResult}
            className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-medium text-white transition-colors hover:bg-slate-800 disabled:cursor-not-allowed disabled:bg-slate-300 dark:bg-slate-100 dark:text-slate-900 dark:hover:bg-white dark:disabled:bg-slate-700 dark:disabled:text-slate-400"
          >
            {resultSubmitting ? t('balance.quickResult.submitting') : t('balance.quickResult.submit')}
          </button>
        </div>

        {resultSubmitError && (
          <Alert variant="destructive" appearance="light" size="sm" className="mt-3">
            <AlertIcon icon="destructive">!</AlertIcon>
            <AlertContent>
              <AlertDescription>{resultSubmitError}</AlertDescription>
            </AlertContent>
          </Alert>
        )}
        {resultSubmitSuccess && (
          <div className="mt-3 rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-xs text-emerald-700 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300">
            {isSuperAdmin
              ? t('balance.quickResult.success', { matchId: resultSubmitSuccess.matchId })
              : t('balance.quickResult.successGeneric')}
          </div>
        )}
      </article>
    </section>
  )
}
