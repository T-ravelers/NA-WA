# 1단계: 100만 건에서 미납률 1·10·30%

2026-12-21~22에 쟀다. 정산 구성원 100만 건, 정산당 10명, 분포는 `recent`(최근일수록 미납이 많음)이고
미납 행은 모두 리마인더 대상이다. 해석은
[NOTIFICATION_API.md의 "미납자 조회 측정"](../../../backend/docs/NOTIFICATION_API.md#미납자-조회-측정)에 있다.

- 커서 0에서 시작해 100건씩 0건이 나올 때까지 읽었다. 워밍업 1회를 버리고 3회 쟀고 시간 상한은 없었다.
- 이때는 저장 프로시저 안에서 반복했다. 2단계는 클라이언트에서 반복하므로(`measure.py`) 두 단계의 시간을
  그대로 견주지 않는다.
- 미납률 1%는 맥 잠자기 기록을 남기기 전에 쟀다. 10%와 30%는 측정 구간에 잠자기가 없었다.

| 미납률 | 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 호출 수 | 첫 100건 중앙값(ms) | 첫 테이블 (type, key) |
| ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| 1% | A 미납 인덱스 숨김, 힌트 없음 | 4.531 | 4.438 | 4.410 | 4.438 | 101 | 72.66 | s (ALL, NULL) |
| 1% | B 힌트 없음 | 0.028 | 0.028 | 0.029 | 0.028 | 101 | 0.50 | sm (range, idx_settlement_members_request_status) |
| 1% | C STRAIGHT_JOIN | 0.029 | 0.029 | 0.029 | 0.029 | 101 | 0.48 | sm (range, idx_settlement_members_request_status) |
| 1% | D 둘 다(현재 코드) | 0.030 | 0.029 | 0.030 | 0.030 | 101 | 0.47 | sm (range, idx_settlement_members_request_status) |
| 10% | A 미납 인덱스 숨김, 힌트 없음 | 243.479 | 244.587 | 245.783 | 244.587 | 1,001 | 483.84 | s (ALL, NULL) |
| 10% | B 힌트 없음 | 235.715 | 235.484 | 235.855 | 235.715 | 1,001 | 494.18 | s (ALL, NULL) |
| 10% | C STRAIGHT_JOIN | 0.292 | 0.293 | 0.301 | 0.293 | 1,001 | 4.35 | sm (range, PRIMARY) |
| 10% | D 둘 다(현재 코드) | 0.253 | 0.253 | 0.253 | 0.253 | 1,001 | 0.41 | sm (range, idx_settlement_members_request_status) |
| 30% | A 미납 인덱스 숨김, 힌트 없음 | 1013.382 | 1012.738 | 1013.211 | 1013.211 | 3,001 | 724.69 | s (ALL, NULL) |
| 30% | B 힌트 없음 | 1028.548 | 1029.061 | 1027.599 | 1028.548 | 3,001 | 727.81 | s (ALL, NULL) |
| 30% | C STRAIGHT_JOIN | 0.502 | 0.532 | 0.545 | 0.532 | 3,001 | 2.58 | sm (range, PRIMARY) |
| 30% | D 둘 다(현재 코드) | 0.726 | 0.730 | 0.727 | 0.727 | 3,001 | 0.39 | sm (range, idx_settlement_members_request_status) |

## 인덱스 통계

통계는 기본 설정(표본 20페이지) 그대로 두고 `ANALYZE TABLE` 뒤의 값을 적었다. 시드의 상태 값은
`PENDING`과 `PAID` 두 가지인데 `n_diff_pfx01`은 모두 1로 잡혔다.

| 데이터 | 구성원 수 추정 | 미납 인덱스 `n_diff_pfx01` (표본) | 정산 수 추정 |
| --- | ---: | ---: | ---: |
| 미납률 1% | 994,896 | 1 (3) | 98,892 |
| 미납률 10% | 995,212 | 1 (3) | 98,892 |
| 미납률 30% | 995,433 | 1 (3) | 98,892 |

## 실행 계획 원문

아래는 조건마다 커서 0에서 남긴 `EXPLAIN`과 `EXPLAIN ANALYZE` 원문이다.

## 미납률 1% — A 미납 인덱스 숨김, 힌트 없음

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | perf635_recent_1000000_r1.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r1.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (actual time=93.7..93.7 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=93.7..93.7 rows=100 loops=1)
        -> Stream results  (cost=16015 rows=5.46) (actual time=2.67..93.2 rows=10000 loops=1)
            -> Nested loop inner join  (cost=16015 rows=5.46) (actual time=2.67..92.5 rows=10000 loops=1)
                -> Nested loop inner join  (cost=15976 rows=109) (actual time=2.67..86.3 rows=10000 loops=1)
                    -> Nested loop inner join  (cost=15938 rows=109) (actual time=2.66..81.5 rows=10000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.128..13.4 rows=10000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0121..9.35 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00551..0.00647 rows=1 loops=10000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00489..0.00596 rows=10 loops=10000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=377e-6..391e-6 rows=1 loops=10000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=486e-6..532e-6 rows=1 loops=10000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=379e-6..394e-6 rows=1 loops=10000)
```

## 미납률 1% — B 힌트 없음

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r1.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.361..0.6 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.359..0.595 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.357..0.53 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.352..0.411 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.345..0.356 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.274..0.28 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=396e-6..409e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00103..0.00108 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=917e-6..931e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=522e-6..568e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=427e-6..439e-6 rows=1 loops=100)
```

## 미납률 1% — C STRAIGHT_JOIN

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r1.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.268..0.5 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.268..0.497 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.266..0.434 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.264..0.385 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.261..0.272 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.26..0.267 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=998e-6..0.00105 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=889e-6..899e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=390e-6..405e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=491e-6..538e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=403e-6..415e-6 rows=1 loops=100)
```

## 미납률 1% — D 둘 다(현재 코드)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r1.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r1.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.283..0.545 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.281..0.539 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.279..0.469 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.277..0.415 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.27..0.283 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.266..0.274 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00115..0.0012 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00103..0.00105 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=423e-6..438e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=552e-6..602e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=444e-6..466e-6 rows=1 loops=100)
```

## 미납률 10% — A 미납 인덱스 숨김, 힌트 없음

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | perf635_recent_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (actual time=563..563 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=563..563 rows=100 loops=1)
        -> Stream results  (cost=16016 rows=5.46) (actual time=0.087..558 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16016 rows=5.46) (actual time=0.0834..553 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15978 rows=109) (actual time=0.0733..495 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15940 rows=109) (actual time=0.0641..452 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.0456..17.9 rows=75000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.00538..10.7 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00457..0.00569 rows=1.33 loops=75000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.95) (actual time=0.0041..0.0052 rows=10 loops=75000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=334e-6..349e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=445e-6..493e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=346e-6..361e-6 rows=1 loops=100000)
```

## 미납률 10% — B 힌트 없음

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | perf635_recent_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (actual time=557..557 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=557..557 rows=100 loops=1)
        -> Stream results  (cost=16016 rows=5.46) (actual time=0.0909..553 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16016 rows=5.46) (actual time=0.0873..548 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15978 rows=109) (actual time=0.0785..490 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15940 rows=109) (actual time=0.0709..447 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.0518..18 rows=75000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0108..10.9 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.0045..0.00562 rows=1.33 loops=75000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.95) (actual time=0.00404..0.00514 rows=10 loops=75000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=332e-6..347e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=447e-6..494e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=347e-6..362e-6 rows=1 loops=100000)
```

## 미납률 10% — C STRAIGHT_JOIN

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 497606 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=102425 rows=16.6) (actual time=0.566..5.84 rows=100 loops=1)
    -> Nested loop inner join  (cost=102425 rows=16.6) (actual time=0.565..5.84 rows=100 loops=1)
        -> Nested loop inner join  (cost=102309 rows=332) (actual time=0.563..5.76 rows=100 loops=1)
            -> Nested loop inner join  (cost=102193 rows=332) (actual time=0.561..5.69 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=99871 rows=6634) (actual time=0.557..5.54 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=99871 rows=497606) (actual time=0.0225..4.3 rows=31623 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00138..0.00143 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00119..0.0012 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=510e-6..524e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=645e-6..695e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=505e-6..522e-6 rows=1 loops=100)
```

## 미납률 10% — D 둘 다(현재 코드)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=92904 rows=6.8) (actual time=0.225..0.422 rows=100 loops=1)
    -> Nested loop inner join  (cost=92904 rows=6.8) (actual time=0.225..0.418 rows=100 loops=1)
        -> Nested loop inner join  (cost=92856 rows=136) (actual time=0.223..0.362 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=136) (actual time=0.222..0.318 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.218..0.229 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.218..0.225 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=751e-6..798e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=639e-6..654e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=333e-6..347e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=432e-6..481e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=337e-6..351e-6 rows=1 loops=100)
```

## 미납률 30% — A 미납 인덱스 숨김, 힌트 없음

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | perf635_recent_1000000_r30.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r30.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r30.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (actual time=890..890 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=890..890 rows=100 loops=1)
        -> Stream results  (cost=16018 rows=5.46) (actual time=0.0957..878 rows=300000 loops=1)
            -> Nested loop inner join  (cost=16018 rows=5.46) (actual time=0.087..864 rows=300000 loops=1)
                -> Nested loop inner join  (cost=15979 rows=109) (actual time=0.0709..691 rows=300000 loops=1)
                    -> Nested loop inner join  (cost=15941 rows=109) (actual time=0.0597..561 rows=300000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.041..18.9 rows=91666 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0133..10.9 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00435..0.00575 rows=3.27 loops=91666)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.95) (actual time=0.00407..0.00517 rows=10 loops=91666)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=336e-6..351e-6 rows=1 loops=300000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=446e-6..494e-6 rows=1 loops=300000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=348e-6..363e-6 rows=1 loops=300000)
```

## 미납률 30% — B 힌트 없음

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | perf635_recent_1000000_r30.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r30.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r30.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (actual time=898..898 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=898..898 rows=100 loops=1)
        -> Stream results  (cost=16018 rows=5.46) (actual time=0.0834..886 rows=300000 loops=1)
            -> Nested loop inner join  (cost=16018 rows=5.46) (actual time=0.0792..871 rows=300000 loops=1)
                -> Nested loop inner join  (cost=15979 rows=109) (actual time=0.063..696 rows=300000 loops=1)
                    -> Nested loop inner join  (cost=15941 rows=109) (actual time=0.0535..564 rows=300000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.034..19.1 rows=91666 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0109..10.9 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00436..0.00578 rows=3.27 loops=91666)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.95) (actual time=0.00409..0.0052 rows=10 loops=91666)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=344e-6..358e-6 rows=1 loops=300000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=452e-6..500e-6 rows=1 loops=300000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=353e-6..368e-6 rows=1 loops=300000)
```

## 미납률 30% — C STRAIGHT_JOIN

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 497716 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r30.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r30.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r30.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=102451 rows=16.6) (actual time=0.348..3.47 rows=100 loops=1)
    -> Nested loop inner join  (cost=102451 rows=16.6) (actual time=0.347..3.46 rows=100 loops=1)
        -> Nested loop inner join  (cost=102335 rows=332) (actual time=0.345..3.39 rows=100 loops=1)
            -> Nested loop inner join  (cost=102219 rows=332) (actual time=0.343..3.34 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=99896 rows=6635) (actual time=0.34..3.24 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=99896 rows=497716) (actual time=0.0216..2.5 rows=18258 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=893e-6..943e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=745e-6..761e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=414e-6..431e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=560e-6..612e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=427e-6..440e-6 rows=1 loops=100)
```

## 미납률 30% — D 둘 다(현재 코드)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 497716 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r30.sm.settlement_id | 1 | 5.00 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r30.sm.appointment_member_id | 1 | 100.00 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r30.am.member_id | 1 | 5.00 | Using where |

```text
-> Limit: 100 row(s)  (cost=226527 rows=16.6) (actual time=0.234..0.44 rows=100 loops=1)
    -> Nested loop inner join  (cost=226527 rows=16.6) (actual time=0.234..0.436 rows=100 loops=1)
        -> Nested loop inner join  (cost=226411 rows=332) (actual time=0.232..0.372 rows=100 loops=1)
            -> Nested loop inner join  (cost=226295 rows=332) (actual time=0.23..0.328 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=223972 rows=6635) (actual time=0.227..0.238 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=223972 rows=497716) (actual time=0.226..0.232 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=760e-6..805e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=647e-6..659e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=345e-6..359e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=508e-6..557e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=415e-6..427e-6 rows=1 loops=100)
```
