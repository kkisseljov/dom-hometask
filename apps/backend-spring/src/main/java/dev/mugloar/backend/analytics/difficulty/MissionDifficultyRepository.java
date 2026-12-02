package dev.mugloar.backend.analytics.difficulty;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;

/** Stores and reads difficulty estimates derived from saved boards and Solve attempts. */
@Repository
class MissionDifficultyRepository {

    private final JdbcTemplate jdbc;

    MissionDifficultyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Requires a caller transaction. The table lock serializes refreshes until the transaction ends
     * and permits ordinary reads.
     */
    void lockForRefresh() {
        jdbc.execute("lock table mission_difficulty in share row exclusive mode");
    }

    /**
     * Recalculates the catalog in one statement after the caller takes the refresh lock.
     * <ol>
     *   <li>{@code eligible_ads} selects plain or successfully normalized ads with a nonblank label.</li>
     *   <li>{@code labels} combines saved labels and eligible ad labels, including labels without attempts.</li>
     *   <li>{@code totals} joins attempts by the exact saved ad ID and counts each outcome by label.</li>
     * </ol>
     * The final left join keeps every label. Missing counts become zero and the estimate stays null
     * when there are no known outcomes. The upsert replaces the saved values using one statement timestamp.
     *
     * @return the number of catalog rows inserted or updated
     */
    int replaceEstimates() {
        // Trim Unicode whitespace only to test eligibility. The original label is used for grouping.
        return jdbc.update("""
                with eligible_ads as (
                    select id, difficulty_label as label
                    from board_ad
                    where (extra_fields ->> 'encrypted' is null or encoding_normalized)
                      and btrim(difficulty_label,
                          U&'\\0009\\000A\\000B\\000C\\000D\\0020\\0085\\00A0\\1680\\2000\\2001\\2002\\2003'
                          || U&'\\2004\\2005\\2006\\2007\\2008\\2009\\200A\\2028\\2029\\202F\\205F\\3000') <> ''
                ), labels as (
                    select label from mission_difficulty
                    union
                    select label from eligible_ads
                ), totals as (
                    select ad.label,
                           count(*) filter (where attempt.success is true) as success_count,
                           count(*) filter (where attempt.success is false) as failure_count,
                           count(*) filter (where attempt.success is null) as unknown_count
                    from eligible_ads ad
                    join solve_attempt attempt on attempt.board_ad_id = ad.id
                    group by ad.label
                )
                insert into mission_difficulty (
                    label, success_count, failure_count, unknown_count, estimated_probability, calculated_at
                )
                select labels.label,
                       coalesce(totals.success_count, 0),
                       coalesce(totals.failure_count, 0),
                       coalesce(totals.unknown_count, 0),
                       totals.success_count::numeric / nullif(totals.success_count + totals.failure_count, 0),
                       statement_timestamp()
                from labels left join totals using (label)
                on conflict (label) do update set
                    success_count = excluded.success_count,
                    failure_count = excluded.failure_count,
                    unknown_count = excluded.unknown_count,
                    estimated_probability = excluded.estimated_probability,
                    calculated_at = excluded.calculated_at
                """);
    }

    /** Reads the saved rows in the fixed bytewise order of their original labels. */
    List<MissionDifficulty> findAll() {
        return jdbc.query("""
                select label, success_count, failure_count, unknown_count, estimated_probability, calculated_at
                from mission_difficulty
                -- The API contract requires bytewise label order across database locales.
                order by label collate "C"
                """, (row, index) -> {

            var calculatedAt = row.getObject("calculated_at", OffsetDateTime.class);
            return new MissionDifficulty(
                    row.getString("label"),
                    row.getLong("success_count"),
                    row.getLong("failure_count"),
                    row.getLong("unknown_count"),
                    row.getBigDecimal("estimated_probability"),
                    calculatedAt == null ? null : calculatedAt.toInstant()
            );
        });
    }
}
