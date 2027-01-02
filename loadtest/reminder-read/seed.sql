-- 미납 리마인더 쿼리 측정용 시드.
-- seed.sh가 DB를 만들고 Flyway로 스키마를 올린 뒤, 이 파일 앞에 아래 세 변수를 붙여 실행한다.
--   @dist  'clustered' | 'scattered' | 'recent'
--   @paid  이미 낸 구성원 행 수 (예: 10000000)
--   @due   리마인더 대상인 미납 행 수 (예: 100000)
--
-- 구성원 행 번호 i = 1..(@paid + @due). 정산 하나에 10명씩, 번호 순서대로 붙는다.
-- 어느 번호가 미납인지가 분포다.
--   clustered  미납이 맨 뒤에 한 덩어리.          [이미 냄 ......][미납]
--   scattered  미납이 전체에 고르게 흩어짐.        [냄 냄 미납 냄 냄 미납 ...]
--   recent     번호가 클수록(최근 정산일수록) 미납이 많다. 미납 확률이 0에서 2 × 미납률까지
--              번호를 따라 직선으로 오른다. [냄 냄 냄 .. 냄 미납 냄 .. 미납 냄 미납 미납]
--              미납률 50% 이하에서만 쓴다(맨 끝 확률이 100%를 넘지 않게).
-- 실제 서비스는 recent에 가장 가깝다.
--
-- 미납이 하나도 없는 정산은 COMPLETED, 나머지는 REQUESTED다. 정산은 모두 오래전에 만들어서
-- 미납 행은 전부 첫 리마인더 대상이다. 번호는 10억부터 써서 Flyway 시드 행과 겹치지 않는다.

SET SESSION foreign_key_checks = 0;
SET SESSION unique_checks = 0;

DROP TABLE IF EXISTS seed_seq;
CREATE TABLE seed_seq (n INT PRIMARY KEY);
INSERT INTO seed_seq (n)
WITH RECURSIVE s AS (SELECT 1 AS n UNION ALL SELECT n + 1 FROM s WHERE n < 1000000)
SELECT n FROM s;

DROP FUNCTION IF EXISTS seed_is_pending;
DROP PROCEDURE IF EXISTS seed_reminder;

DELIMITER //

-- 번호 i가 미납인가. 분포별 규칙이 이 한 곳에만 있다.
CREATE FUNCTION seed_is_pending(i BIGINT, dist VARCHAR(20), paid BIGINT, due BIGINT)
RETURNS BOOLEAN DETERMINISTIC
BEGIN
    DECLARE total BIGINT DEFAULT paid + due;
    DECLARE step BIGINT DEFAULT GREATEST(1, total DIV due);
    RETURN CASE dist
        WHEN 'clustered' THEN i > paid
        WHEN 'scattered' THEN MOD(i, step) = 0 AND i DIV step <= due
        -- 누적 미납 수 C(i) = due × i² / total²가 정수 하나를 넘는 자리가 미납이다. 합은 정확히 due.
        -- 1,000만 건이면 due × i²가 BIGINT를 넘어서 DECIMAL로 계산한다.
        WHEN 'recent' THEN CAST(due AS DECIMAL(40, 0)) * i * i DIV (CAST(total AS DECIMAL(40, 0)) * total)
                         > CAST(due AS DECIMAL(40, 0)) * (i - 1) * (i - 1) DIV (CAST(total AS DECIMAL(40, 0)) * total)
    END;
END //

CREATE PROCEDURE seed_reminder(IN dist VARCHAR(20), IN paid BIGINT, IN due BIGINT)
BEGIN
    DECLARE total BIGINT DEFAULT paid + due;
    DECLARE settlements BIGINT DEFAULT CEIL(total / 10);
    DECLARE appointments BIGINT DEFAULT CEIL(settlements / 100);
    DECLARE pool BIGINT DEFAULT 100000;
    DECLARE base BIGINT DEFAULT 0;

    IF dist NOT IN ('clustered', 'scattered', 'recent') OR due <= 0 OR paid < 0 THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'dist는 clustered|scattered|recent, due는 1 이상';
    END IF;
    IF dist = 'recent' AND due * 2 > total THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'recent는 미납률 50% 이하만';
    END IF;

    -- 회원 10만 명을 돌려 쓴다. 약속 하나에 10명, 정산 100개가 약속 하나를 같이 쓴다.
    INSERT INTO members (member_id, display_name)
    SELECT 1000000000 + n, CONCAT('perf-m-', n) FROM seed_seq WHERE n <= pool;
    INSERT INTO explore_items (item_id, created_by, reviewed_by, item_type, approval_status,
                               visibility_status, reviewed_at)
    VALUES (1000000001, 1000000001, 1000000001, 'PLACE', 'APPROVED', 'VISIBLE', '2004-05-01 00:00:00');
    INSERT INTO appointments (appointment_id, item_id, host_member_id, language_code, appointment_name,
                              max_members, deposit_amount, activity_start_at, activity_end_at)
    SELECT 1000000000 + n, 1000000001, 1000000000 + 1 + MOD(n, pool), 'en', CONCAT('perf-a-', n),
           100, 5000, '2004-05-31 10:00:00', '2004-05-31 12:00:00'
    FROM seed_seq WHERE n <= appointments;
    INSERT INTO appointment_members (appointment_member_id, appointment_id, member_id)
    SELECT 1000000000 + n, 1000000000 + (n - 1) DIV 10 + 1, 1000000000 + 1 + MOD(n - 1, pool)
    FROM seed_seq WHERE n <= appointments * 10;

    -- 100만 개씩 넣고 커밋한다. 한 문장에 1,000만 건을 넣으면 undo가 커져 느려진다.
    WHILE base < settlements DO
        INSERT INTO wallet_transfers (transfer_id, currency_code, transfer_number, transfer_type,
                                      transfer_status, amount, completed_at)
        SELECT 1000000000 + base + n, 'KRW', CONCAT('perf-s-', base + n), 'QR_PAYMENT', 'COMPLETED', 100,
               '2004-06-01 12:00:00'
        FROM seed_seq WHERE base + n <= settlements;
        INSERT INTO settlements (settlement_id, appointment_id, created_by_member_id, payer_member_id,
                                 source_transfer_id, idempotency_key, request_fingerprint, settlement_status,
                                 split_method, total_amount, payer_share_amount, receivable_amount, created_at)
        SELECT 1000000000 + base + n, 1000000000 + (base + n - 1) DIV 100 + 1,
               1000000000 + 1 + MOD(base + n, pool), 1000000000 + 1 + MOD(base + n, pool),
               1000000000 + base + n, CONCAT('perf-', base + n), REPEAT('a', 64), 'REQUESTED', 'EQUAL',
               100, 40, 60, '2004-06-01 12:00:00'
        FROM seed_seq WHERE base + n <= settlements;
        COMMIT;
        SET base = base + 1000000;
    END WHILE;

    SET base = 0;
    WHILE base < total DO
        INSERT INTO settlement_members (settlement_member_id, settlement_id, appointment_member_id,
                                        share_amount, request_status, paid_transfer_id, paid_at)
        SELECT 1000000000 + i, 1000000000 + (i - 1) DIV 10 + 1,
               1000000000 + ((i - 1) DIV 10) DIV 100 * 10 + MOD(i - 1, 10) + 1,
               6, IF(p, 'PENDING', 'PAID'), IF(p, NULL, 2000000000 + i), IF(p, NULL, '2004-06-02 12:00:00')
        FROM (SELECT base + n AS i, seed_is_pending(base + n, dist, paid, due) AS p
              FROM seed_seq WHERE base + n <= total) x;
        INSERT INTO wallet_transfers (transfer_id, currency_code, transfer_number, transfer_type,
                                      transfer_status, amount, completed_at)
        SELECT paid_transfer_id, 'KRW', CONCAT('perf-p-', paid_transfer_id - 2000000000), 'SETTLEMENT',
               'COMPLETED', 6, '2004-06-02 12:00:00'
        FROM settlement_members
        WHERE settlement_member_id BETWEEN 1000000000 + base + 1 AND 1000000000 + base + 1000000
          AND request_status = 'PAID';
        COMMIT;
        SET base = base + 1000000;
    END WHILE;

    -- 미납이 없는 정산은 끝난 정산이다.
    UPDATE settlements s
    SET s.settlement_status = 'COMPLETED', s.completed_at = '2004-06-03 12:00:00'
    WHERE s.settlement_id > 1000000000
      AND NOT EXISTS (SELECT 1 FROM settlement_members sm
                      WHERE sm.settlement_id = s.settlement_id AND sm.request_status = 'PENDING');
    COMMIT;
END //

DELIMITER ;

CALL seed_reminder(@dist, @paid, @due);

DROP PROCEDURE seed_reminder;
DROP FUNCTION seed_is_pending;
DROP TABLE seed_seq;

ANALYZE TABLE settlement_members, settlements, appointment_members, members, wallet_transfers;

SELECT @dist AS dist,
       (SELECT COUNT(*) FROM settlement_members WHERE request_status = 'PENDING') AS pending,
       (SELECT COUNT(*) FROM settlement_members WHERE request_status = 'PAID') AS paid,
       (SELECT COUNT(*) FROM settlements WHERE settlement_status = 'REQUESTED') AS requested_settlements,
       (SELECT COUNT(*) FROM settlements WHERE settlement_status = 'COMPLETED') AS completed_settlements;
