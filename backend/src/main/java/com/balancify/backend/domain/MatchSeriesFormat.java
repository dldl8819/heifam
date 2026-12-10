package com.balancify.backend.domain;

/**
 * BEST_OF_THREE: three PPP games, over once a team has two wins.
 * MIXED_THREE: PPP, PPT and PPZ; a game either team cannot field becomes PPP. A tournament series
 * plays all three, a multi-balance series stops at two wins like a best of three.
 * RANDOM_THREE: two of PPT, PPZ and PTZ drawn at random when the series starts and played in that
 * order, with PPP as game 1 or game 2 (also drawn), whatever the players can play; a multi-balance
 * 3:3 series only, over at two wins.
 */
public enum MatchSeriesFormat {
    BEST_OF_THREE,
    MIXED_THREE,
    RANDOM_THREE
}
