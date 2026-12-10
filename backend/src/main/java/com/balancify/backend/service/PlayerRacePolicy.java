package com.balancify.backend.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class PlayerRacePolicy {

    private static final List<String> RACE_ORDER = List.of("P", "T", "Z");
    private static final Set<String> ASSIGNED_RACES = Set.of("P", "T", "Z");

    private PlayerRacePolicy() {
    }

    public static String normalizeCapability(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("선수 종족 정보가 올바르지 않습니다.");
        }

        String normalized = value.trim().toUpperCase(Locale.ROOT);
        LinkedHashSet<String> races = new LinkedHashSet<>();
        for (char race : normalized.toCharArray()) {
            String token = String.valueOf(race);
            if (!ASSIGNED_RACES.contains(token)) {
                throw new IllegalArgumentException("선수 종족 정보가 올바르지 않습니다.");
            }
            races.add(token);
        }

        if (races.isEmpty() || races.size() > 3) {
            throw new IllegalArgumentException("선수 종족 정보가 올바르지 않습니다.");
        }

        return RACE_ORDER.stream()
            .filter(races::contains)
            .reduce("", String::concat);
    }

    public static String normalizeCapabilityOrDefault(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return normalizeCapability(value);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }

    public static String normalizeAssignedRace(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!ASSIGNED_RACES.contains(normalized)) {
            throw new IllegalArgumentException("배정 종족 정보가 올바르지 않습니다.");
        }
        return normalized;
    }

    public static List<String> playableRaces(String capability) {
        String normalized = normalizeCapability(capability);
        List<String> playable = new ArrayList<>(normalized.length());
        for (char race : normalized.toCharArray()) {
            playable.add(String.valueOf(race));
        }
        return List.copyOf(playable);
    }

    public static String toDisplayRace(String capability) {
        return normalizeCapabilityOrDefault(capability, "P");
    }

    public static String primaryRace(String capability) {
        List<String> playable = playableRaces(capability);
        return playable.isEmpty() ? "P" : playable.getFirst();
    }

    public static TeamRaceAssignment assignToComposition(List<String> capabilities, String raceComposition) {
        if (raceComposition == null || raceComposition.isBlank()) {
            return new TeamRaceAssignment(
                capabilities.stream().map(PlayerRacePolicy::primaryRace).toList()
            );
        }

        List<String> slots = raceComposition.chars()
            .mapToObj(race -> String.valueOf((char) race))
            .toList();
        List<PlayerCapability> orderedPlayers = new ArrayList<>();
        for (int index = 0; index < capabilities.size(); index++) {
            List<String> playable = playableRaces(capabilities.get(index));
            orderedPlayers.add(new PlayerCapability(index, playable));
        }

        orderedPlayers.sort((left, right) -> {
            if (left.playableRaces().size() != right.playableRaces().size()) {
                return Integer.compare(left.playableRaces().size(), right.playableRaces().size());
            }
            String leftValue = String.join("", left.playableRaces());
            String rightValue = String.join("", right.playableRaces());
            int compare = leftValue.compareTo(rightValue);
            if (compare != 0) {
                return compare;
            }
            return Integer.compare(left.originalIndex(), right.originalIndex());
        });

        Map<String, Integer> remaining = new LinkedHashMap<>();
        for (String slot : slots) {
            remaining.merge(slot, 1, Integer::sum);
        }

        String[] assigned = new String[capabilities.size()];
        if (!assignPlayer(0, orderedPlayers, remaining, assigned)) {
            return null;
        }

        return new TeamRaceAssignment(List.of(assigned));
    }

    public static TeamRaceAssignment assignToComposition(
        List<String> capabilities,
        String raceComposition,
        boolean allowManualOverride
    ) {
        if (capabilities == null) {
            return null;
        }
        TeamRaceAssignment assignment = assignToComposition(capabilities, raceComposition);
        if (assignment != null || !allowManualOverride) {
            return assignment;
        }
        if (capabilities == null || raceComposition == null || capabilities.size() != raceComposition.length()) {
            return null;
        }

        List<String> assignedRaces = raceComposition.chars()
            .mapToObj(race -> normalizeAssignedRace(String.valueOf((char) race)))
            .toList();
        return new TeamRaceAssignment(assignedRaces);
    }

    /**
     * The race each player takes for a composition whatever they can play: the usual assignment
     * when the team can field it, otherwise the one that puts the most players on a race they can
     * play, earlier players taking Protoss first. Null only when the composition does not fit the team.
     */
    public static TeamRaceAssignment assignClosest(List<String> capabilities, String raceComposition) {
        if (capabilities == null || raceComposition == null || capabilities.size() != raceComposition.length()) {
            return null;
        }
        TeamRaceAssignment assignment = assignToComposition(capabilities, raceComposition);
        if (assignment != null) {
            return assignment;
        }

        Map<String, Integer> remaining = new LinkedHashMap<>();
        for (char slot : raceComposition.toCharArray()) {
            String race = String.valueOf(slot);
            if (!ASSIGNED_RACES.contains(race)) {
                return null;
            }
            remaining.merge(race, 1, Integer::sum);
        }
        List<List<String>> playable = capabilities.stream()
            .map(capability -> playableRaces(normalizeCapabilityOrDefault(capability, "P")))
            .toList();
        String[] best = new String[capabilities.size()];
        closestAssignment(0, playable, remaining, new String[capabilities.size()], 0, best, new int[] {-1});
        return new TeamRaceAssignment(List.of(best));
    }

    // Tries every way to hand out the remaining races, keeping the first with the most players on a race they play.
    private static void closestAssignment(
        int index,
        List<List<String>> playable,
        Map<String, Integer> remaining,
        String[] current,
        int fits,
        String[] best,
        int[] bestFits
    ) {
        if (index >= playable.size()) {
            if (fits > bestFits[0]) {
                bestFits[0] = fits;
                System.arraycopy(current, 0, best, 0, current.length);
            }
            return;
        }
        for (String race : RACE_ORDER) {
            int left = remaining.getOrDefault(race, 0);
            if (left == 0) {
                continue;
            }
            remaining.put(race, left - 1);
            current[index] = race;
            int fit = playable.get(index).contains(race) ? 1 : 0;
            closestAssignment(index + 1, playable, remaining, current, fits + fit, best, bestFits);
            remaining.put(race, left);
        }
        current[index] = null;
    }

    private static boolean assignPlayer(
        int index,
        List<PlayerCapability> orderedPlayers,
        Map<String, Integer> remaining,
        String[] assigned
    ) {
        if (index >= orderedPlayers.size()) {
            return remaining.values().stream().allMatch(value -> value == 0);
        }

        PlayerCapability player = orderedPlayers.get(index);
        List<String> options = player.playableRaces().stream()
            .filter(race -> remaining.getOrDefault(race, 0) > 0)
            .sorted((left, right) -> {
                int leftRemaining = remaining.getOrDefault(left, 0);
                int rightRemaining = remaining.getOrDefault(right, 0);
                if (leftRemaining != rightRemaining) {
                    return Integer.compare(leftRemaining, rightRemaining);
                }
                return left.compareTo(right);
            })
            .toList();

        for (String option : options) {
            assigned[player.originalIndex()] = option;
            remaining.put(option, remaining.get(option) - 1);
            if (assignPlayer(index + 1, orderedPlayers, remaining, assigned)) {
                return true;
            }
            remaining.put(option, remaining.get(option) + 1);
            assigned[player.originalIndex()] = null;
        }

        return false;
    }

    private record PlayerCapability(
        int originalIndex,
        List<String> playableRaces
    ) {
    }

    public record TeamRaceAssignment(
        List<String> assignedRaces
    ) {
    }
}
