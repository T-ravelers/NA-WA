-- 같은 여정·같은 날·같은 장소의 "한 장" 규칙을 담기(약속 없는) 카드에만 남긴다.
-- 같은 카페에서 10시와 19시 약속에 각각 참여하면 약속 카드가 두 장이어야 한다(#410).
-- 약속 하나가 한 여정에 두 장 생기는 것은 uq_trip_items_trip_appointment(V17)가 계속 막는다.
-- 이전 규칙이 더 엄격하므로 기존 행은 그대로 통과한다.
ALTER TABLE trip_items
    DROP INDEX uq_trip_items_trip_item_date;

CREATE UNIQUE INDEX uq_trip_items_trip_item_date
    ON trip_items (
        trip_id,
        item_id,
        visit_date,
        (IF(deleted_at IS NULL AND appointment_id IS NULL, 1, NULL))
    );
