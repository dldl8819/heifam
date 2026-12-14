-- Two marks on matches, one for ratings and one for the games of a multi-balance series.
--
-- rated_outside_series: since 2026-12-12 only multi-balance series move MMR (RankedMatchPolicy).
-- Results entered before that, outside a series, did move it and stay as they are: they are marked
-- here, so a full recalculation or a corrected winner keeps rating them. Nothing entered later is
-- marked. The time is when the version with the new rule took over.
alter table public.matches
    add column if not exists rated_outside_series boolean not null default false;

update public.matches
set rated_outside_series = true
where balance_series_id is null
  and winning_team is not null
  and coalesce(result_recorded_at, played_at) < timestamptz '2026-12-12 12:10:09+00';

-- series_ready_at: every game of a multi-balance series is now set up when the series starts, but
-- is played only once the game before it has its result. This is when its turn came; its
-- predictions open then, not when the row was made. Null while it waits, and for other matches.
alter table public.matches
    add column if not exists series_ready_at timestamptz;

update public.matches
set series_ready_at = created_at
where balance_series_id is not null
  and series_ready_at is null;
