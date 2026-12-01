package com.balancify.backend.repository;

import com.balancify.backend.domain.PrizeEventEntry;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PrizeEventEntryRepository extends JpaRepository<PrizeEventEntry, Long> {

    List<PrizeEventEntry> findByEventIdOrderByScoreDescPlayerIdAsc(Long eventId);

    // One statement, run at once: Hibernate would flush new rows before deleting managed ones, and a
    // player entered again would hit the (event_id, player_id) unique key.
    @Modifying(flushAutomatically = true)
    @Query("delete from PrizeEventEntry entry where entry.eventId = :eventId")
    int deleteAllOfEvent(@Param("eventId") Long eventId);
}
