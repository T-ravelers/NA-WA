# 2단계: 1000만 건과 분포 3가지 (2027-01-02)

잰 것은 후보 조회 SELECT뿐이다. 잠금, 알림 INSERT, 푸시는 재지 않았다.

## 요약

중앙값(초). 워밍업 1회를 버리고 3회 쟀다. 생략한 조건은 없다.

| 데이터 | B 힌트 없음 | C STRAIGHT_JOIN | D 둘 다(현재 코드) | E FORCE INDEX만 |
| --- | ---: | ---: | ---: | ---: |
| 0. 100만 건, 미납 10만, 최근일수록 많음 | 30초 초과로 중단 | 0.537 | 0.503 | 0.502 |
| 1. 1000만 건, 미납 10만, 최근일수록 많음 | 0.636 | 0.592 | 0.647 | 0.622 |
| 2. 1000만 건, 미납 100만, 최근일수록 많음 | 30초 초과로 중단 | 7.010 | 6.239 | 6.579 |
| 3. 1000만 건, 미납 10만, 전체 균등 | 0.577 | 0.576 | 0.580 | 0.552 |
| 4. 1000만 건, 미납 10만, 맨 끝에 연속 | 0.380 | 0.380 | 0.471 | 0.482 |

- 힌트가 없는 B는 미납률 10%인 두 데이터(0, 2)에서 30초 안에 끝나지 못했다. 1%인 세 데이터에서는 D와 비슷하거나 더 빨랐다.
- **이 측정 범위에서는 힌트 두 개가 모두 필요하다는 근거가 나오지 않았다.** `FORCE INDEX`만 쓴 E가 다섯 데이터 모두에서 구성원 테이블부터 읽었고, 시간도 D와 비슷했다.

## 환경과 방법

- 로컬 Docker의 일회용 MySQL 8.4.13. Apple M5, macOS 26.6.2, Docker 29.6.1, VM은 CPU 10개·메모리 7.75GiB
- 저장소 커밋 `a1b25521`. SQL은 매퍼 XML에서 꺼내 힌트만 바꿨고 기준값은 `maxCount=3`, 두 기준 시각 모두 `2004-06-13 00:00:00`이다.
- 주요 설정: `innodb_buffer_pool_size=3GB`, `innodb_adaptive_hash_index=OFF`, `innodb_io_capacity=10000`, `innodb_flush_log_at_trx_commit=2`, `log_bin=OFF`, `innodb_redo_log_capacity=2GB`, `sort_buffer_size`·`join_buffer_size=256KB`, `tmp_table_size=16MB`, `innodb_stats_persistent=ON`(표본 20페이지), 격리 수준 REPEATABLE READ. `optimizer_switch`는 기본값이다.
- 데이터 0은 [1단계](./stage1-1m.md)의 미납률 10% DB를 다시 쟀다. DB 이름의 앞부분(`perf635_`)은 측정 당시 이름이고, 지금 `seed.sh`는 `reminder_`로 만든다.
- 표의 시간은 커서 0부터 0건이 나올 때까지의 전체 시간이다. 호출마다 보내는 `SET SESSION max_execution_time`의 왕복 시간도 들어 있다. SELECT만 더한 값은 조건마다 따로 적었다.
- 클라이언트는 같은 컨테이너 안의 mysqlsh다. `max_execution_time`이 저장 프로시저 안의 SELECT에는 적용되지 않아 1단계의 프로시저 대신 클라이언트 루프를 썼다.
- 네 조합이 읽은 ID는 순서까지 대조했다. 중단된 B는 끝난 데까지만 대조했고 모두 같았다.
- 조건 1은 시드 직후 첫 측정에서 3회차의 C 1.893초, D 2.430초가 튀어, 쓰기가 잠잠해질 때까지 기다리는 단계를 넣고 다시 쟀다. 위 표는 다시 잰 값이다. 첫 측정의 중앙값은 B 0.689, C 0.912, D 0.816, E 0.611초이다. 조건 2~4에도 같은 대기를 넣었다. 데이터 0은 이 단계를 넣기 전에 쟀지만 새로 시드하지 않은 DB다.

## 실행 계획 비교 (커서 0, 첫 100건)

읽은 행 수는 `EXPLAIN ANALYZE`의 실제 값이다.

| 데이터 | 조합 | 조인 순서 | 구성원 인덱스 | 첫 테이블에서 읽은 행 | 임시 테이블·정렬 |
| --- | --- | --- | --- | ---: | --- |
| 0 | B | s → sm → am → m | uq_settlement_members_member | s 100,000 (sm 약 75만) | 있음 |
| 0 | C | sm → s → am → m | PRIMARY | 31,623 | 없음 |
| 0 | D | sm → s → am → m | 미납 인덱스 | 100 | 없음 |
| 0 | E | sm → am → s → m | 미납 인덱스 | 100 | 없음 |
| 2 | B | s → sm → am → m | uq_settlement_members_member | s 1,000,000 (sm 약 750만) | 있음 |
| 2 | C | sm → s → am → m | PRIMARY | 100,000 | 없음 |
| 2 | D | sm → s → am → m | 미납 인덱스 | 100 | 없음 |
| 2 | E | sm → am → m → s | 미납 인덱스 | 100 | 없음 |
| 1·3·4 | B, E | sm → am → m → s | 미납 인덱스 | 100 | 없음 |
| 1·3·4 | C, D | sm → s → am → m | 미납 인덱스 | 100 | 없음 |

미납 인덱스는 `idx_settlement_members_request_status`다. 커서가 뒤로 가면 B와 C의 계획이 바뀐다. 대상의 5% 간격으로 EXPLAIN한 결과이고, D와 E는 모든 지점에서 미납 인덱스를 썼다.

```text
perf635_recent_10000000_r10 B 0%부터 s(ALL, NULL) → 85%부터 sm(range, idx_settlement_members_request_status)
perf635_recent_10000000_r10 C 0%부터 sm(range, PRIMARY) → 35%부터 sm(range, idx_settlement_members_request_status)
perf635_recent_10000000_r10 D 0%부터 sm(range, idx_settlement_members_request_status)
perf635_recent_10000000_r10 E 0%부터 sm(range, idx_settlement_members_request_status)
perf635_recent_1000000_r10 B 0%부터 s(ALL, NULL) → 90%부터 sm(range, PRIMARY)
perf635_recent_1000000_r10 C 0%부터 sm(range, PRIMARY)
perf635_recent_1000000_r10 D 0%부터 sm(range, idx_settlement_members_request_status)
perf635_recent_1000000_r10 E 0%부터 sm(range, idx_settlement_members_request_status)
perf635_scattered_10000000_r1 B 0%부터 sm(range, idx_settlement_members_request_status)
perf635_scattered_10000000_r1 C 0%부터 sm(range, idx_settlement_members_request_status)
perf635_scattered_10000000_r1 D 0%부터 sm(range, idx_settlement_members_request_status)
perf635_scattered_10000000_r1 E 0%부터 sm(range, idx_settlement_members_request_status)
perf635_clustered_10000000_r1 B 0%부터 sm(range, idx_settlement_members_request_status) → 5%부터 sm(range, PRIMARY)
perf635_clustered_10000000_r1 C 0%부터 sm(range, idx_settlement_members_request_status) → 5%부터 sm(range, PRIMARY)
perf635_clustered_10000000_r1 D 0%부터 sm(range, idx_settlement_members_request_status)
perf635_clustered_10000000_r1 E 0%부터 sm(range, idx_settlement_members_request_status)
```

## 인덱스 통계

통계는 기본 설정(표본 20페이지) 그대로 두고 `ANALYZE TABLE` 뒤의 값을 적었다. 시드의 상태 값은
`PENDING`과 `PAID` 두 가지인데 `n_diff_pfx01`은 모두 1로 잡혔다.

| 데이터 | 구성원 수 추정 | 미납 인덱스 `n_diff_pfx01` (표본) | 정산 수 추정 |
| --- | ---: | ---: | ---: |
| 0 | 995,212 | 1 (3) | 98,952 |
| 1 | 9,948,772 | 1 (3) | 987,879 |
| 2 | 9,945,195 | 1 (3) | 988,488 |
| 3 | 9,948,020 | 1 (3) | 987,879 |
| 4 | 9,932,792 | 1 (3) | 987,879 |

## 해석

### 측정으로 확인한 것

| 비교 | 결과 |
| --- | --- |
| B→C: 조인 순서만 고정 | 데이터 0과 2에서 30초 초과가 각각 0.54초, 7.01초가 됐다. 정산 테이블 전체 읽기와 정렬이 사라졌다. 1·3·4에서는 중앙값 차이가 0.05초 이내다. |
| C→D: 순서 고정 상태에서 인덱스 강제 | 데이터 0은 0.537 → 0.503초, 2는 7.010 → 6.239초. 첫 호출에서 읽는 행이 31,623 → 100, 100,000 → 100으로 줄었다. 4에서는 D가 오히려 느렸다(0.380 → 0.471초). |
| B→E: 인덱스만 강제 | 데이터 0과 2에서 30초 초과가 각각 0.50초, 6.58초가 됐다. `STRAIGHT_JOIN`이 없어도 구성원 테이블부터 읽었다. |
| E→D: 인덱스 강제 상태에서 순서 고정 | 뚜렷한 차이가 없다. 중앙값 차이는 -0.34~+0.03초이고 방향이 일정하지 않으며, 데이터 2에서는 회차별 값의 범위가 겹친다(D 6.23~7.37초, E 6.34~6.70초). |

- **예상과 다른 결과 1: 1000만 건이라고 B가 늘 느리지 않았다.** 미납률 1%인 1·3·4에서는 B도 미납 인덱스를 골랐다.
- **예상과 다른 결과 2: 미납이 맨 끝에 몰린 조건 4에서는 B·C가 D·E보다 세 회차 모두 약 20% 빨랐다.** B·C는 첫 호출 뒤 기본키 범위로 바뀌었고, 남은 구간이 전부 미납이라 버리는 행이 없었다. 차이는 전체 0.1초다.
- **B와 C의 계획은 데이터가 같아도 달라졌다.** 데이터 0을 바꾸지 않고 기본키와 미납 인덱스를 모두 읽어 캐시에 올린 전후로 EXPLAIN했더니, C의 뒤쪽 커서가 기본키에서 미납 인덱스로, B의 전환 지점이 90%에서 85%로 바뀌었다. D와 E는 그대로였다.
- 중단된 B의 전체 예상(데이터 0 약 438초, 데이터 2 약 59,278초)은 앞쪽 호출 평균에 필요한 호출 수를 곱한 **추정치이고 실제보다 크게 나온다.** 데이터 0은 2026-12-22에 상한 없이 쟀을 때 약 236초였다. 뒤쪽 커서일수록 호출이 가벼워지고 끝에서는 계획도 바뀌기 때문이다.

### 힌트가 둘 다 필요한가

- `FORCE INDEX`는 이 데이터에서 혼자서도 느린 계획을 막았다.
- `STRAIGHT_JOIN`도 혼자서 30초 초과는 막았지만, 구성원을 기본키로 훑는 경우가 남았다.
- D에서 `STRAIGHT_JOIN`을 빼도 된다는 결론까지는 아니다. E의 조인 순서는 옵티마이저가 고른 것이고 데이터 0과 나머지에서 이미 서로 달랐다. 이번에는 모든 경우에 구성원 테이블이 첫 번째였을 뿐, 늘 그렇다는 보장은 재지 않았다.
- `STRAIGHT_JOIN`은 `lockTargets`와 함께 쓰는 `dueJoins` 조각에 있다. 잠금 조회에 미치는 영향은 이번 범위 밖이라 재지 않았다.

### 추측 (확인하지 않음)

- B가 미납률 1%에서 인덱스를 고른 것은 정산 테이블을 통째로 읽는 비용과 미납 인덱스를 읽는 비용의 비교가 뒤집혔기 때문으로 보인다. 정산이 100만 개로 늘어 전체 읽기가 비싸졌는데 미납은 10만 건 그대로다.
- 조건 1의 첫 측정과 조건 3의 3회차(B 1.215초, D 1.242초)가 튄 것은 계획이 같았으므로 디스크나 호스트의 다른 부하 때문일 수 있다. 원인은 찾지 않았다.

### 한계

- 다른 트래픽이 없는 로컬 컨테이너 값이라 운영의 절대 시간이 아니다.
- 미납 행을 모두 리마인더 대상으로 만들었다. 이미 보냈거나 탈퇴한 사람이 섞인 경우는 재지 않았다.
- 0.1초 안팎의 차이는 3회 측정으로 우열을 말하기 어렵다(조건 4의 B·C와 D·E 차이는 세 회차 모두 같은 방향).

다시 재는 방법은 [README](../README.md)에 있다.

## 조건별 원본

### 0. 1단계 데이터: 100만 건, 미납 10만, 최근일수록 많음

- DB `perf635_recent_1000000_r10`, 전체 1,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['COMPLETED', '25000'], ['REQUESTED', '75000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 1,000 (1) / 3,000 (3) / 5,000 (5) / 7,000 (7) / 9,000 (9) / 11,000 (11) / 13,000 (13) / 15,000 (15) / 17,000 (17) / 19,000 (19)
- 맥 잠자기: 0회, 측정 2027-01-02 17:38:26 ~ 17:40:35

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| B | 중단 | 중단 | 중단 | 30초 초과 | 68 / 1,001 | 437.485 | 451.68 | 30초 초과로 중단 | 약 438초 |
| C | 0.537 | 0.540 | 0.536 | 0.537 | 1,001 / 1,001 | 0.477 | 5.19 | 완료, 행 수 = 미납 건수 | - |
| D | 0.512 | 0.503 | 0.497 | 0.503 | 1,001 / 1,001 | 0.443 | 0.74 | 완료, 행 수 = 미납 건수 | - |
| E | 0.501 | 0.510 | 0.502 | 0.502 | 1,001 / 1,001 | 0.442 | 0.71 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): BCDE → CDEB → DEBC → EBCD

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): B 29.777/29.604/29.749, C 0.477/0.479/0.475, D 0.447/0.443/0.437, E 0.442/0.449/0.443

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98952 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | perf635_recent_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=528..528 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=528..528 rows=100 loops=1)
        -> Stream results  (cost=16096 rows=5.47) (actual time=0.788..524 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16096 rows=5.47) (actual time=0.787..519 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15988 rows=109) (actual time=0.784..463 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15949 rows=109) (actual time=0.781..421 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10208 rows=1649) (actual time=0.0717..16.9 rows=75000 loops=1)
                            -> Table scan on s  (cost=10208 rows=98952) (actual time=0.026..9.68 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00428..0.00529 rows=1.33 loops=75000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.95) (actual time=0.00386..0.0048 rows=10 loops=75000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=326e-6..340e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.887 rows=0.05) (actual time=433e-6..479e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.887 rows=1) (actual time=334e-6..349e-6 rows=1 loops=100000)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 sm(range, idx_settlement_members_request_status) → am(eq_ref, PRIMARY) → s(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using index condition; Using where

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 497606 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=102636 rows=16.6) (actual time=0.571..4.97 rows=100 loops=1)
    -> Nested loop inner join  (cost=102636 rows=16.6) (actual time=0.571..4.96 rows=100 loops=1)
        -> Nested loop inner join  (cost=102309 rows=332) (actual time=0.569..4.9 rows=100 loops=1)
            -> Nested loop inner join  (cost=102193 rows=332) (actual time=0.567..4.85 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=99871 rows=6634) (actual time=0.562..4.73 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=99871 rows=497606) (actual time=0.0368..3.62 rows=31623 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00112..0.00116 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=965e-6..979e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=370e-6..385e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.887 rows=0.05) (actual time=500e-6..548e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.887 rows=1) (actual time=372e-6..388e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 sm(range, idx_settlement_members_request_status) → s(eq_ref, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using index condition; Using where; 99% 지점 sm(range, idx_settlement_members_request_status) → s(eq_ref, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using index condition; Using where

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=92990 rows=6.8) (actual time=0.217..0.395 rows=100 loops=1)
    -> Nested loop inner join  (cost=92990 rows=6.8) (actual time=0.217..0.392 rows=100 loops=1)
        -> Nested loop inner join  (cost=92856 rows=136) (actual time=0.215..0.337 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=136) (actual time=0.214..0.296 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.212..0.222 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.212..0.217 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=609e-6..654e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=493e-6..509e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=315e-6..330e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.887 rows=0.05) (actual time=423e-6..469e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.887 rows=1) (actual time=328e-6..344e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=93895 rows=6.8) (actual time=0.145..0.32 rows=100 loops=1)
    -> Nested loop inner join  (cost=93895 rows=6.8) (actual time=0.145..0.317 rows=100 loops=1)
        -> Nested loop inner join  (cost=93761 rows=136) (actual time=0.144..0.263 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=2721) (actual time=0.142..0.192 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.141..0.15 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.141..0.145 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=315e-6..332e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=580e-6..625e-6 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=462e-6..475e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.887 rows=0.05) (actual time=413e-6..459e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.887 rows=1) (actual time=321e-6..336e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음


### 1. 1000만 건, 미납 10만, 최근일수록 많음

- DB `perf635_recent_10000000_r1`, 전체 10,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '1000000']], 정산 상태: [['COMPLETED', '900000'], ['REQUESTED', '100000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 1,000 (0.1) / 3,000 (0.3) / 5,000 (0.5) / 7,000 (0.7) / 9,000 (0.9) / 11,000 (1.1) / 13,000 (1.3) / 15,000 (1.5) / 17,000 (1.7) / 19,000 (1.9)
- 맥 잠자기: 0회, 측정 2027-01-02 17:45:21 ~ 17:45:45

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| B | 0.792 | 0.636 | 0.583 | 0.636 | 1,001 / 1,001 | 0.575 | 0.94 | 완료, 행 수 = 미납 건수 | - |
| C | 0.592 | 0.588 | 0.606 | 0.592 | 1,001 / 1,001 | 0.530 | 0.92 | 완료, 행 수 = 미납 건수 | - |
| D | 0.579 | 0.647 | 0.672 | 0.647 | 1,001 / 1,001 | 0.584 | 0.89 | 완료, 행 수 = 미납 건수 | - |
| E | 0.622 | 0.627 | 0.579 | 0.622 | 1,001 / 1,001 | 0.558 | 0.92 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): BCDE → CDEB → DEBC → EBCD

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): B 0.728/0.576/0.524, C 0.530/0.528/0.545, D 0.519/0.584/0.604, E 0.559/0.563/0.520

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=113087 rows=6.8) (actual time=0.83..1.14 rows=100 loops=1)
    -> Nested loop inner join  (cost=113087 rows=6.8) (actual time=0.826..1.13 rows=100 loops=1)
        -> Nested loop inner join  (cost=113040 rows=136) (actual time=0.82..0.979 rows=100 loops=1)
            -> Nested loop inner join  (cost=112087 rows=2721) (actual time=0.568..0.647 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=111135 rows=2721) (actual time=0.559..0.572 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=111135 rows=204124) (actual time=0.553..0.561 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=617e-6..630e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=715e-6..760e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=610e-6..629e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00138..0.00143 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00125..0.00127 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=112183 rows=6.8) (actual time=0.517..1.06 rows=100 loops=1)
    -> Nested loop inner join  (cost=112183 rows=6.8) (actual time=0.516..1.05 rows=100 loops=1)
        -> Nested loop inner join  (cost=112135 rows=136) (actual time=0.512..0.899 rows=100 loops=1)
            -> Nested loop inner join  (cost=112087 rows=136) (actual time=0.51..0.769 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=111135 rows=2721) (actual time=0.504..0.539 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=111135 rows=204124) (actual time=0.504..0.524 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00208..0.00212 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00162..0.00163 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=0.00114..0.00115 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=0.00128..0.00135 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=0.001..0.00103 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=112183 rows=6.8) (actual time=0.239..0.466 rows=100 loops=1)
    -> Nested loop inner join  (cost=112183 rows=6.8) (actual time=0.239..0.463 rows=100 loops=1)
        -> Nested loop inner join  (cost=112135 rows=136) (actual time=0.237..0.394 rows=100 loops=1)
            -> Nested loop inner join  (cost=112087 rows=136) (actual time=0.235..0.34 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=111135 rows=2721) (actual time=0.232..0.243 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=111135 rows=204124) (actual time=0.231..0.238 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=827e-6..875e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=712e-6..728e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=446e-6..460e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=557e-6..603e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=455e-6..471e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=113087 rows=6.8) (actual time=0.185..0.412 rows=100 loops=1)
    -> Nested loop inner join  (cost=113087 rows=6.8) (actual time=0.185..0.409 rows=100 loops=1)
        -> Nested loop inner join  (cost=113040 rows=136) (actual time=0.183..0.314 rows=100 loops=1)
            -> Nested loop inner join  (cost=112087 rows=2721) (actual time=0.182..0.246 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=111135 rows=2721) (actual time=0.18..0.192 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=111135 rows=204124) (actual time=0.18..0.187 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=429e-6..443e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=539e-6..587e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=437e-6..452e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=818e-6..865e-6 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=617e-6..633e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음


### 2. 1000만 건, 미납 100만, 최근일수록 많음

- DB `perf635_recent_10000000_r10`, 전체 10,000,000건, 미납 1,000,000건, 그중 리마인더 대상 1,000,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '1000000']], 정산 상태: [['COMPLETED', '250000'], ['REQUESTED', '750000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 10,000 (1) / 30,000 (3) / 50,000 (5) / 70,000 (7) / 90,000 (9) / 110,000 (11) / 130,000 (13) / 150,000 (15) / 170,000 (17) / 190,000 (19)
- 맥 잠자기: 0회, 측정 2027-01-02 17:49:45 ~ 17:53:33

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| B | 중단 | 중단 | 중단 | 30초 초과 | 5 / 10,001 | 5927.159 | 5737.28 | 30초 초과로 중단 | 약 59,278초 |
| C | 8.499 | 6.366 | 7.010 | 7.010 | 10,001 / 10,001 | 0.633 | 20.69 | 완료, 행 수 = 미납 건수 | - |
| D | 7.367 | 6.239 | 6.233 | 6.239 | 10,001 / 10,001 | 0.558 | 6.27 | 완료, 행 수 = 미납 건수 | - |
| E | 6.336 | 6.579 | 6.705 | 6.579 | 10,001 / 10,001 | 0.590 | 4.25 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): BCDE → CDEB → DEBC → EBCD

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): B 29.022/29.870/29.636, C 7.353/5.713/6.333, D 6.622/5.553/5.576, E 5.730/5.905/5.992

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 988488 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | perf635_recent_10000000_r10.s.settlement_id | 10 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=7534..7534 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=7534..7534 rows=100 loops=1)
        -> Stream results  (cost=161520 rows=56) (actual time=0.976..7472 rows=1e+6 loops=1)
            -> Nested loop inner join  (cost=161520 rows=56) (actual time=0.968..7406 rows=1e+6 loops=1)
                -> Nested loop inner join  (cost=161128 rows=1120) (actual time=0.939..6727 rows=1e+6 loops=1)
                    -> Nested loop inner join  (cost=160736 rows=1120) (actual time=0.921..6197 rows=1e+6 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=101902 rows=16473) (actual time=0.347..388 rows=750000 loops=1)
                            -> Table scan on s  (cost=101902 rows=988488) (actual time=0.0506..298 rows=1e+6 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.55 rows=0.068) (actual time=0.00628..0.00764 rows=1.33 loops=750000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.55 rows=10.2) (actual time=0.00575..0.00707 rows=10 loops=750000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=416e-6..432e-6 rows=1 loops=1e+6)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=532e-6..583e-6 rows=1 loops=1e+6)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=415e-6..431e-6 rows=1 loops=1e+6)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 sm(range, idx_settlement_members_request_status) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) → s(eq_ref, PRIMARY) / Using index condition; Using where

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 4972597 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=1.02e+6 rows=100) (actual time=4.01..27.8 rows=100 loops=1)
    -> Nested loop inner join  (cost=1.02e+6 rows=166) (actual time=4.01..27.8 rows=100 loops=1)
        -> Nested loop inner join  (cost=1.02e+6 rows=3314) (actual time=3.99..27.6 rows=100 loops=1)
            -> Nested loop inner join  (cost=1.02e+6 rows=3314) (actual time=3.98..27.4 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=998020 rows=66290) (actual time=3.93..26.1 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=998020 rows=4.97e+6) (actual time=0.192..21.9 rows=100000 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.0127..0.0128 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.0124..0.0124 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=0.00208..0.0021 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=0.00146..0.00151 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=0.00127..0.00128 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 sm(range, idx_settlement_members_request_status) → s(eq_ref, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using index condition; Using where; 99% 지점 sm(range, idx_settlement_members_request_status) → s(eq_ref, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using index condition; Using where

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 2126884 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=968108 rows=70.9) (actual time=2.4..2.71 rows=100 loops=1)
    -> Nested loop inner join  (cost=968108 rows=70.9) (actual time=2.4..2.71 rows=100 loops=1)
        -> Nested loop inner join  (cost=967611 rows=1418) (actual time=2.4..2.63 rows=100 loops=1)
            -> Nested loop inner join  (cost=967115 rows=1418) (actual time=2.39..2.57 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=957190 rows=28353) (actual time=2.38..2.39 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=957190 rows=2.13e+6) (actual time=2.37..2.38 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00159..0.00166 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00145..0.00146 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=502e-6..517e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=610e-6..661e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=503e-6..521e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 2126884 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_recent_10000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_recent_10000000_r10.sm.settlement_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=977534 rows=70.9) (actual time=0.315..0.554 rows=100 loops=1)
    -> Nested loop inner join  (cost=977534 rows=70.9) (actual time=0.315..0.551 rows=100 loops=1)
        -> Nested loop inner join  (cost=977037 rows=1418) (actual time=0.312..0.447 rows=100 loops=1)
            -> Nested loop inner join  (cost=967114 rows=28353) (actual time=0.309..0.377 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=957190 rows=28353) (actual time=0.307..0.32 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=957190 rows=2.13e+6) (actual time=0.306..0.313 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=464e-6..476e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=550e-6..610e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=441e-6..457e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=894e-6..947e-6 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=767e-6..781e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음


### 3. 1000만 건, 미납 10만, 전체 균등

- DB `perf635_scattered_10000000_r1`, 전체 10,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '1000000']], 정산 상태: [['COMPLETED', '900000'], ['REQUESTED', '100000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1) / 10,000 (1)
- 맥 잠자기: 0회, 측정 2027-01-02 17:58:06 ~ 17:58:28

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| B | 0.544 | 0.577 | 1.215 | 0.577 | 1,001 / 1,001 | 0.516 | 0.60 | 완료, 행 수 = 미납 건수 | - |
| C | 0.576 | 0.540 | 0.699 | 0.576 | 1,001 / 1,001 | 0.514 | 1.12 | 완료, 행 수 = 미납 건수 | - |
| D | 0.580 | 0.531 | 1.242 | 0.580 | 1,001 / 1,001 | 0.515 | 0.66 | 완료, 행 수 = 미납 건수 | - |
| E | 0.552 | 0.562 | 0.530 | 0.552 | 1,001 / 1,001 | 0.492 | 0.59 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): BCDE → CDEB → DEBC → EBCD

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): B 0.484/0.516/1.137, C 0.514/0.481/0.635, D 0.516/0.473/1.172, E 0.493/0.499/0.471

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=93817 rows=6.8) (actual time=1.22..1.52 rows=100 loops=1)
    -> Nested loop inner join  (cost=93817 rows=6.8) (actual time=1.22..1.51 rows=100 loops=1)
        -> Nested loop inner join  (cost=93770 rows=136) (actual time=1.18..1.25 rows=100 loops=1)
            -> Nested loop inner join  (cost=92817 rows=2721) (actual time=1.16..1.2 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91865 rows=2721) (actual time=1.13..1.15 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91865 rows=204124) (actual time=0.887..0.897 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=363e-6..385e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=338e-6..385e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=223e-6..240e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00245..0.0025 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.0023..0.00231 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=92913 rows=6.8) (actual time=0.18..0.325 rows=100 loops=1)
    -> Nested loop inner join  (cost=92913 rows=6.8) (actual time=0.18..0.322 rows=100 loops=1)
        -> Nested loop inner join  (cost=92865 rows=136) (actual time=0.179..0.28 rows=100 loops=1)
            -> Nested loop inner join  (cost=92817 rows=136) (actual time=0.177..0.261 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91865 rows=2721) (actual time=0.174..0.186 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91865 rows=204124) (actual time=0.174..0.181 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=620e-6..668e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=503e-6..516e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=101e-6..116e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=202e-6..250e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=93.4e-6..109e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=92913 rows=6.8) (actual time=0.15..0.284 rows=100 loops=1)
    -> Nested loop inner join  (cost=92913 rows=6.8) (actual time=0.15..0.281 rows=100 loops=1)
        -> Nested loop inner join  (cost=92865 rows=136) (actual time=0.149..0.248 rows=100 loops=1)
            -> Nested loop inner join  (cost=92817 rows=136) (actual time=0.148..0.23 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91865 rows=2721) (actual time=0.145..0.157 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91865 rows=204124) (actual time=0.145..0.151 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=598e-6..644e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=475e-6..490e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=87.9e-6..98.3e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=188e-6..233e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=91.3e-6..107e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_scattered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=93817 rows=6.8) (actual time=0.158..0.303 rows=100 loops=1)
    -> Nested loop inner join  (cost=93817 rows=6.8) (actual time=0.157..0.3 rows=100 loops=1)
        -> Nested loop inner join  (cost=93770 rows=136) (actual time=0.155..0.221 rows=100 loops=1)
            -> Nested loop inner join  (cost=92817 rows=2721) (actual time=0.154..0.186 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91865 rows=2721) (actual time=0.152..0.165 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91865 rows=204124) (actual time=0.151..0.159 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=115e-6..132e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=210e-6..259e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=106e-6..120e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=654e-6..705e-6 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=519e-6..533e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음


### 4. 1000만 건, 미납 10만, 맨 끝에 연속

- DB `perf635_clustered_10000000_r1`, 전체 10,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '1000000']], 정산 상태: [['COMPLETED', '990000'], ['REQUESTED', '10000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 100,000 (10)
- 맥 잠자기: 0회, 측정 2027-01-02 18:01:57 ~ 18:02:15

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| B | 0.398 | 0.380 | 0.376 | 0.380 | 1,001 / 1,001 | 0.322 | 0.49 | 완료, 행 수 = 미납 건수 | - |
| C | 0.380 | 0.379 | 0.383 | 0.380 | 1,001 / 1,001 | 0.321 | 0.48 | 완료, 행 수 = 미납 건수 | - |
| D | 0.471 | 0.480 | 0.471 | 0.471 | 1,001 / 1,001 | 0.413 | 0.49 | 완료, 행 수 = 미납 건수 | - |
| E | 0.470 | 0.482 | 0.487 | 0.482 | 1,001 / 1,001 | 0.423 | 0.51 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): BCDE → CDEB → DEBC → EBCD

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): B 0.336/0.322/0.319, C 0.321/0.320/0.324, D 0.414/0.420/0.413, E 0.413/0.423/0.427

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=158665 rows=6.8) (actual time=0.155..0.301 rows=100 loops=1)
    -> Nested loop inner join  (cost=158665 rows=6.8) (actual time=0.148..0.291 rows=100 loops=1)
        -> Nested loop inner join  (cost=158617 rows=136) (actual time=0.145..0.254 rows=100 loops=1)
            -> Nested loop inner join  (cost=155864 rows=2721) (actual time=0.139..0.192 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=153106 rows=2721) (actual time=0.131..0.14 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=153106 rows=204124) (actual time=0.125..0.13 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.914 rows=1) (actual time=368e-6..388e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.912 rows=0.05) (actual time=465e-6..512e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.912 rows=1) (actual time=366e-6..379e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=243e-6..290e-6 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=117e-6..128e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 sm(range, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) → s(eq_ref, PRIMARY) / Using where; 99% 지점 sm(range, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) → s(eq_ref, PRIMARY) / Using where

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=154334 rows=6.8) (actual time=0.139..0.295 rows=100 loops=1)
    -> Nested loop inner join  (cost=154334 rows=6.8) (actual time=0.139..0.292 rows=100 loops=1)
        -> Nested loop inner join  (cost=154197 rows=136) (actual time=0.137..0.233 rows=100 loops=1)
            -> Nested loop inner join  (cost=154059 rows=136) (actual time=0.136..0.183 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=153106 rows=2721) (actual time=0.134..0.148 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=153106 rows=204124) (actual time=0.134..0.139 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=221e-6..268e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=109e-6..125e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.914 rows=1) (actual time=403e-6..415e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.912 rows=0.05) (actual time=458e-6..505e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.912 rows=1) (actual time=356e-6..372e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 sm(range, PRIMARY) → s(eq_ref, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using where; 99% 지점 sm(range, PRIMARY) → s(eq_ref, PRIMARY) → am(eq_ref, PRIMARY) → m(eq_ref, PRIMARY) / Using where

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=154334 rows=6.8) (actual time=0.132..0.28 rows=100 loops=1)
    -> Nested loop inner join  (cost=154334 rows=6.8) (actual time=0.132..0.276 rows=100 loops=1)
        -> Nested loop inner join  (cost=154197 rows=136) (actual time=0.124..0.211 rows=100 loops=1)
            -> Nested loop inner join  (cost=154059 rows=136) (actual time=0.122..0.166 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=153106 rows=2721) (actual time=0.121..0.131 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=153106 rows=204124) (actual time=0.121..0.126 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=217e-6..265e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=106e-6..123e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.914 rows=1) (actual time=353e-6..369e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.912 rows=0.05) (actual time=530e-6..577e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.912 rows=1) (actual time=425e-6..443e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | perf635_clustered_10000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=158665 rows=6.8) (actual time=0.143..0.302 rows=100 loops=1)
    -> Nested loop inner join  (cost=158665 rows=6.8) (actual time=0.143..0.299 rows=100 loops=1)
        -> Nested loop inner join  (cost=158617 rows=136) (actual time=0.141..0.261 rows=100 loops=1)
            -> Nested loop inner join  (cost=155864 rows=2721) (actual time=0.139..0.198 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=153106 rows=2721) (actual time=0.137..0.149 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=153106 rows=204124) (actual time=0.137..0.144 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.914 rows=1) (actual time=385e-6..398e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.912 rows=0.05) (actual time=497e-6..546e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.912 rows=1) (actual time=382e-6..396e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=241e-6..288e-6 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=113e-6..130e-6 rows=1 loops=100)
```

뒤쪽 커서의 계획: 50% 지점 커서 0과 같음; 99% 지점 커서 0과 같음
