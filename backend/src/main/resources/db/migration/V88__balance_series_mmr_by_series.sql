-- A multi-balance series started from now on moves ratings once: only the game that gives a team
-- its second win changes MMR, by that game's usual amount, so the team that wins the series takes
-- one game's worth (BalanceSeriesRatingPolicy). Every game is still recorded with its winner.
-- Series already there keep moving ratings with every game, so they default to false.
alter table public.balance_series
    add column if not exists mmr_by_series boolean not null default false;
