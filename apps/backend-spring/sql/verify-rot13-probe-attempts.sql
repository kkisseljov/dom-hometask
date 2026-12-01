SELECT
    session.id AS session_id,
    ad.id AS board_ad_id,
    board.id AS snapshot_id,
    attempt.id AS attempt_id,
    ad.encoding_original_ad_id,
    ad.ad_id AS decoded_ad_id,
    board.exchange_id AS messages_exchange_id,
    board.exchange_order AS messages_exchange_order,
    attempt.exchange_id AS solve_exchange_id,
    attempt.exchange_order AS solve_exchange_order,
    attempt.http_status,
    attempt.success,
    attempt.error_code,
    attempt.after_turn,
    attempt.after_lives
FROM solve_attempt attempt
JOIN board_ad ad ON ad.id = attempt.board_ad_id
JOIN board_snapshot board ON board.id = ad.snapshot_id
JOIN game_session session ON session.id = board.session_id
WHERE session.strategy_version = 'rot13-probe-with-healing-v1'
    AND ad.encoding_normalized
    AND ad.extra_fields -> 'encrypted' = '2'::jsonb
ORDER BY session.id, attempt.exchange_order;
