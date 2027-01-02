# 4단계: 100만 건, 미납률 1%에서 분포 3가지 (2027-01-02)

2단계의 1000만 건 1%와 비교할 수 있게 100만 건의 1%를 분포 3가지로 쟀다. 잰 것은 후보 조회 SELECT뿐이다.
잠금, 알림 INSERT, 푸시는 재지 않았다.

## 요약

중앙값(초). 워밍업 1회를 버리고 3회 쟀다. 세 데이터 모두 100만 건, 정산당 10명, 미납 1만 건이다.

| 분포 | A 인덱스 제외, 힌트 없음 | B 힌트 없음 | C STRAIGHT_JOIN | D 둘 다(현재 코드) | E FORCE INDEX만 |
| --- | ---: | ---: | ---: | ---: | ---: |
| recent: 최근일수록 많음 | 7.398 | 0.112 | 0.096 | 0.090 | 0.094 |
| scattered: 전체 균등 | 6.997 | 0.114 | 0.104 | 0.089 | 0.088 |
| clustered: 맨 끝에 연속 | 0.113 | 0.070 | 0.130 | 0.093 | 0.117 |

- **1%에서 효과를 낸 것은 힌트가 아니라 인덱스다.** recent와 scattered에서 인덱스를 쓴 B는 A보다 약 60배 빨랐다.
- **B~E의 우열은 가릴 수 없다.** 회차별 값의 범위가 세 분포 모두 겹친다.

## 환경과 방법

- 로컬 Docker의 일회용 MySQL 8.4.13, 버퍼 풀 3GB. Apple M5, macOS, Docker 29.6.1, VM은 CPU 10개·메모리 7.75GiB
- 저장소 커밋 `55f72765`. 기준값과 MySQL 설정은 [2단계](./stage2-10m.md#환경과-방법)와 같고, 조합 A~E와 반복 방법, 30초 상한은
  [3단계](./stage3-1m-distributions.md#환경과-방법)와 같다.
- 시드를 모두 마친 뒤 하나씩 차례로 쟀다. 다섯 조합이 읽은 ID는 순서까지 모두 같았다.
- **디스크 읽기는 모든 조합과 회차에서 0이었다.** 필요한 데이터가 전부 메모리에 있을 때의 값이다.
- 시키지 않은 다른 컨테이너가 함께 돌고 있었다. 측정 앞뒤에 쓰던 CPU의 합(100%가 1코어)은 recent 130% → 104%,
  scattered 107% → 1%, clustered 3% → 1%였다.

## 데이터 확인

세 데이터 모두 전체 1,000,000건, 미납 10,000건이고 미납 행이 전부 리마인더 대상이다. 아래는 번호를 10등분한 구간별 미납 건수다.

| 분포 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 미납이 있는 정산 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recent | 100 | 300 | 500 | 700 | 900 | 1,100 | 1,300 | 1,500 | 1,700 | 1,900 | 10,000 |
| scattered | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 1,000 | 10,000 |
| clustered | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 10,000 | 1,000 |

테이블과 인덱스의 크기(MB)다.

| 테이블 | 인덱스 | recent 1% | scattered 1% | clustered 1% |
| --- | --- | ---: | ---: | ---: |
| `settlement_members` | `PRIMARY`(데이터 포함) | 83.6 | 83.6 | 83.6 |
| `settlement_members` | `fk_settlement_members_appointment_member` | 36.6 | 36.6 | 36.6 |
| `settlement_members` | `uq_settlement_members_member` | 28.6 | 28.6 | 28.6 |
| `settlement_members` | `uq_settlement_members_paid_transfer` | 22.6 | 22.6 | 23.6 |
| `settlement_members` | `idx_settlement_members_request_status` | 15.5 | 15.5 | 16.5 |
| `settlement_members` | **합계** | **186.9** | **186.9** | **188.9** |
| `settlements` | `PRIMARY`(데이터 포함) | 19.5 | 19.5 | 19.5 |
| `settlements` | `uq_settlements_creator_idempotency` | 3.5 | 3.5 | 3.5 |
| `settlements` | `fk_settlements_appointment` | 2.5 | 2.5 | 2.5 |
| `settlements` | `fk_settlements_payer` | 2.5 | 2.5 | 2.5 |
| `settlements` | `uq_settlements_source_transfer` | 2.5 | 2.5 | 2.5 |
| `settlements` | **합계** | **30.6** | **30.6** | **30.6** |

`ANALYZE TABLE` 뒤의 통계다.

| 분포 | 구성원 수 추정 | 미납 인덱스 `n_diff_pfx01` (표본) | 커서 0에서 미납 행 추정 (실제) | 정산 수 추정 |
| --- | ---: | ---: | ---: | ---: |
| recent | 994,896 | 1 (3) | 10,000 (10,000) | 98,892 |
| scattered | 994,896 | 1 (3) | 10,000 (10,000) | 98,892 |
| clustered | 993,392 | 1 (3) | 10,000 (10,000) | 98,892 |

## 실행 계획 비교

커서 위치별 첫 테이블이다. 대상의 5% 간격으로 EXPLAIN했다. "미납 인덱스"는 `idx_settlement_members_request_status`다.

| 분포 | A | B, C | D, E |
| --- | --- | --- | --- |
| recent | 정산 전체 읽기 → 95%부터 구성원 기본키 | 미납 인덱스 | 미납 인덱스 |
| scattered | 정산 전체 읽기 | 미납 인덱스 | 미납 인덱스 |
| clustered | 정산 전체 읽기 → 5%부터 구성원 기본키 | 미납 인덱스 → 5%부터 구성원 기본키 | 미납 인덱스 |

커서 0의 `EXPLAIN ANALYZE`에서 B~E는 모두 구성원 100행을 읽었고 정렬이 없었다.

## 해석

- 1%에서는 힌트가 없어도 옵티마이저가 미납 인덱스를 골랐다. 힌트를 더한 이득은 보이지 않았다.
- D와 E는 확인한 모든 커서 위치에서 계획이 바뀌지 않았다. clustered의 B와 C는 5%부터 기본키로 바뀌었다.
- **예상과 다른 결과: clustered는 인덱스를 빼도 0.113초에 끝났다.** 미납이 있는 정산이 1,000개뿐이고, 커서 5%부터는 미납만 이어지는
  구간을 기본키로 읽었다.

### 100만 건 1%와 1000만 건 1%

[2단계](./stage2-10m.md)와 이번 값이고 둘 다 버퍼 풀 3GB다. 2단계에는 A가 없어 B~E만 본다. 미납이 1만 건에서 10만 건으로 늘어 호출도 101번에서
1,001번으로 늘었다. 잰 때가 달라 시간의 작은 차이는 비교하지 않는다.

| 분포 | 전체 | B | C | D | E |
| --- | ---: | ---: | ---: | ---: | ---: |
| recent | 100만 | 0.112 | 0.096 | 0.090 | 0.094 |
| recent | 1000만 | 0.636 | 0.592 | 0.647 | 0.622 |
| scattered | 100만 | 0.114 | 0.104 | 0.089 | 0.088 |
| scattered | 1000만 | 0.577 | 0.576 | 0.580 | 0.552 |
| clustered | 100만 | 0.070 | 0.130 | 0.093 | 0.117 |
| clustered | 1000만 | 0.380 | 0.380 | 0.471 | 0.482 |

- 계획은 같았다. B~E 모두 커서 0에서 미납 인덱스를 썼고, clustered의 B와 C만 두 크기 모두 5%부터 기본키로 바뀌었다.
- 어느 쪽도 30초를 넘기지 않았다. 1%에서 힌트 없이도 인덱스를 고른 것은 1000만 건만의 일이 아니었다.

### 결론

현재 코드(D)를 유지한다. 1%만 보면 힌트가 없어도 되지만, [3단계](./stage3-1m-distributions.md)의 10%에서는 힌트가 없으면 세 분포
모두 30초를 넘겼다. 두 힌트가 모두 필요하다는 근거는 이번에도 나오지 않았다.

### 한계

- 버퍼 풀 3GB에서 데이터가 모두 메모리에 올라간 로컬 값이다. 메모리가 작은 운영 환경의 결과나 절대 시간으로 읽을 수 없다.
- 미납 행은 모두 리마인더 대상이다. 이미 보냈거나 탈퇴한 사람이 섞인 경우는 재지 않았다.

다시 재는 방법은 [README](../README.md)에 있다.

## 조건별 원본

### 1. recent, 미납 1%

- DB `reminder_recent_1000000_r1`, 전체 1,000,000건, 미납 10,000건, 그중 리마인더 대상 10,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['COMPLETED', '90000'], ['REQUESTED', '10000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 100 (0.1) / 300 (0.3) / 500 (0.5) / 700 (0.7) / 900 (0.9) / 1,100 (1.1) / 1,300 (1.3) / 1,500 (1.5) / 1,700 (1.7) / 1,900 (1.9)
- 맥 잠자기: 0회, 측정 2027-01-02 21:44:59 ~ 21:45:41

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| A | 7.398 | 7.611 | 7.345 | 7.398 | 101 / 101 | 73.036 | 108.01 | 완료, 행 수 = 미납 건수 | - |
| B | 0.095 | 0.112 | 0.138 | 0.112 | 101 / 101 | 1.008 | 3.20 | 완료, 행 수 = 미납 건수 | - |
| C | 0.094 | 0.213 | 0.096 | 0.096 | 101 / 101 | 0.842 | 1.20 | 완료, 행 수 = 미납 건수 | - |
| D | 0.090 | 0.113 | 0.087 | 0.090 | 101 / 101 | 0.788 | 1.07 | 완료, 행 수 = 미납 건수 | - |
| E | 0.094 | 0.144 | 0.088 | 0.094 | 101 / 101 | 0.820 | 1.06 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): ABCDE → BCDEA → CDEAB → DEABC

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): A 7.377/7.591/7.325, B 0.084/0.102/0.126, C 0.083/0.169/0.085, D 0.080/0.098/0.077, E 0.083/0.125/0.078

디스크 읽기(3회). 괄호는 캐시에 없어 디스크로 간 비율이다.

| 조합 | Innodb_buffer_pool_reads | Innodb_buffer_pool_read_requests | Innodb_pages_read(미리 읽기 포함) |
| --- | --- | --- | --- |
| A | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 25,533,017 · 25,533,102 · 25,532,845 | 0 · 0 · 0 |
| B | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 168,420 · 168,420 · 168,420 | 0 · 0 · 0 |
| C | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 168,420 · 168,420 · 169,441 | 0 · 0 · 0 |
| D | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 166,541 · 166,541 · 166,541 | 0 · 0 · 0 |
| E | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 166,541 · 166,541 · 166,541 | 0 · 0 · 0 |

#### A — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | reminder_recent_1000000_r1.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### A — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=127..127 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=127..127 rows=100 loops=1)
        -> Stream results  (cost=16015 rows=5.46) (actual time=1.01..126 rows=10000 loops=1)
            -> Nested loop inner join  (cost=16015 rows=5.46) (actual time=1..125 rows=10000 loops=1)
                -> Nested loop inner join  (cost=15976 rows=109) (actual time=1..116 rows=10000 loops=1)
                    -> Nested loop inner join  (cost=15938 rows=109) (actual time=0.996..109 rows=10000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.423..19.7 rows=10000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.235..14 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00736..0.00873 rows=1 loops=10000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00652..0.00799 rows=10 loops=10000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=570e-6..593e-6 rows=1 loops=10000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=727e-6..797e-6 rows=1 loops=10000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=560e-6..583e-6 rows=1 loops=10000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 95%부터 sm(range, PRIMARY)

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.5..0.834 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.5..0.829 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.494..0.665 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.49..0.571 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.486..0.5 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.387..0.394 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=572e-6..593e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=748e-6..813e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=605e-6..625e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.251 rows=0.05) (actual time=0.00146..0.00153 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.251 rows=1) (actual time=0.0013..0.00132 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.239..0.525 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.238..0.521 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.236..0.425 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.235..0.361 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.23..0.244 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.23..0.237 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=982e-6..0.00105 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=825e-6..848e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=504e-6..526e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=768e-6..829e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=519e-6..544e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.227..0.511 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.226..0.507 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.224..0.409 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.222..0.345 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.218..0.232 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.217..0.224 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=949e-6..0.00101 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=780e-6..798e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=521e-6..540e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=769e-6..834e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=631e-6..652e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.am.member_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.223..0.493 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.223..0.488 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.22..0.377 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.218..0.293 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.215..0.229 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.215..0.222 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=502e-6..520e-6 rows=1 loops=100)
            -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=658e-6..722e-6 rows=1 loops=100)
                -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=510e-6..535e-6 rows=1 loops=100)
        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.251 rows=0.05) (actual time=944e-6..0.00101 rows=1 loops=100)
            -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.251 rows=1) (actual time=774e-6..793e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

### 2. scattered, 미납 1%

- DB `reminder_scattered_1000000_r1`, 전체 1,000,000건, 미납 10,000건, 그중 리마인더 대상 10,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['COMPLETED', '90000'], ['REQUESTED', '10000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1) / 1,000 (1)
- 맥 잠자기: 0회, 측정 2027-01-02 21:45:49 ~ 21:46:26

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| A | 7.229 | 6.997 | 6.523 | 6.997 | 101 / 101 | 69.068 | 101.76 | 완료, 행 수 = 미납 건수 | - |
| B | 0.085 | 0.114 | 0.152 | 0.114 | 101 / 101 | 1.027 | 2.56 | 완료, 행 수 = 미납 건수 | - |
| C | 0.095 | 0.104 | 0.156 | 0.104 | 101 / 101 | 0.934 | 0.98 | 완료, 행 수 = 미납 건수 | - |
| D | 0.089 | 0.089 | 0.089 | 0.089 | 101 / 101 | 0.769 | 0.77 | 완료, 행 수 = 미납 건수 | - |
| E | 0.089 | 0.088 | 0.083 | 0.088 | 101 / 101 | 0.761 | 0.78 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): ABCDE → BCDEA → CDEAB → DEABC

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): A 7.199/6.976/6.506, B 0.073/0.104/0.134, C 0.082/0.094/0.139, D 0.077/0.078/0.078, E 0.078/0.077/0.073

디스크 읽기(3회). 괄호는 캐시에 없어 디스크로 간 비율이다.

| 조합 | Innodb_buffer_pool_reads | Innodb_buffer_pool_read_requests | Innodb_pages_read(미리 읽기 포함) |
| --- | --- | --- | --- |
| A | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 24,116,101 · 24,115,599 · 24,116,058 | 0 · 0 · 0 |
| B | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 136,102 · 136,102 · 136,102 | 0 · 0 · 0 |
| C | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 136,102 · 136,102 · 136,102 | 0 · 0 · 0 |
| D | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 134,110 · 134,110 · 134,110 | 0 · 0 · 0 |
| E | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 134,110 · 134,110 · 134,110 | 0 · 0 · 0 |

#### A — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | reminder_scattered_1000000_r1.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### A — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=141..141 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=141..141 rows=100 loops=1)
        -> Stream results  (cost=16015 rows=5.46) (actual time=0.0593..140 rows=10000 loops=1)
            -> Nested loop inner join  (cost=16015 rows=5.46) (actual time=0.0583..138 rows=10000 loops=1)
                -> Nested loop inner join  (cost=15976 rows=109) (actual time=0.0547..132 rows=10000 loops=1)
                    -> Nested loop inner join  (cost=15938 rows=109) (actual time=0.0518..128 rows=10000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.0199..22.8 rows=10000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0175..16.6 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.0102..0.0104 rows=1 loops=10000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00813..0.0096 rows=10 loops=10000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=237e-6..260e-6 rows=1 loops=10000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=406e-6..479e-6 rows=1 loops=10000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=221e-6..243e-6 rows=1 loops=10000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL)

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.355..0.581 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.354..0.575 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.35..0.524 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.34..0.383 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.334..0.35 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.328..0.336 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=168e-6..191e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00121..0.00128 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00102..0.00104 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=321e-6..390e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=171e-6..194e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.344..0.568 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.343..0.563 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.338..0.494 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.334..0.464 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.324..0.34 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.323..0.331 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00103..0.0011 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=840e-6..863e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=153e-6..176e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=475e-6..545e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=177e-6..197e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.369..0.592 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.368..0.587 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.363..0.534 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.359..0.504 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.349..0.364 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.348..0.356 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00119..0.00126 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00101..0.00103 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=156e-6..177e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=325e-6..393e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=173e-6..196e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.365..0.598 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.364..0.592 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.36..0.522 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.351..0.395 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.345..0.362 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.344..0.352 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=176e-6..202e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00106..0.00113 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=864e-6..884e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=347e-6..571e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=194e-6..217e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

### 3. clustered, 미납 1%

- DB `reminder_clustered_1000000_r1`, 전체 1,000,000건, 미납 10,000건, 그중 리마인더 대상 10,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['COMPLETED', '99000'], ['REQUESTED', '1000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 10,000 (10)
- 맥 잠자기: 0회, 측정 2027-01-02 21:46:33 ~ 21:46:42

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| A | 0.203 | 0.113 | 0.107 | 0.113 | 101 / 101 | 0.986 | 37.43 | 완료, 행 수 = 미납 건수 | - |
| B | 0.137 | 0.070 | 0.062 | 0.070 | 101 / 101 | 0.580 | 0.82 | 완료, 행 수 = 미납 건수 | - |
| C | 0.169 | 0.130 | 0.060 | 0.130 | 101 / 101 | 1.032 | 1.52 | 완료, 행 수 = 미납 건수 | - |
| D | 0.178 | 0.093 | 0.082 | 0.093 | 101 / 101 | 0.793 | 1.04 | 완료, 행 수 = 미납 건수 | - |
| E | 0.156 | 0.089 | 0.117 | 0.117 | 101 / 101 | 0.921 | 1.00 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): ABCDE → BCDEA → CDEAB → DEABC

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): A 0.176/0.100/0.095, B 0.112/0.059/0.052, C 0.134/0.104/0.050, D 0.147/0.080/0.072, E 0.132/0.077/0.093

디스크 읽기(3회). 괄호는 캐시에 없어 디스크로 간 비율이다.

| 조합 | Innodb_buffer_pool_reads | Innodb_buffer_pool_read_requests | Innodb_pages_read(미리 읽기 포함) |
| --- | --- | --- | --- |
| A | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 132,750 · 132,750 · 132,750 | 0 · 0 · 0 |
| B | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 47,573 · 47,573 · 47,573 | 0 · 0 · 0 |
| C | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 47,573 · 47,573 · 47,573 | 0 · 0 · 0 |
| D | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 143,278 · 143,278 · 143,278 | 0 · 0 · 0 |
| E | 0 (0.00%) · 0 (0.00%) · 0 (0.00%) | 143,278 · 143,278 · 143,278 | 0 · 0 · 0 |

#### A — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | reminder_clustered_1000000_r1.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### A — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=44.3..44.3 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=44.3..44.3 rows=100 loops=1)
        -> Stream results  (cost=16006 rows=5.45) (actual time=17.9..43.6 rows=10000 loops=1)
            -> Nested loop inner join  (cost=16006 rows=5.45) (actual time=17.9..42.9 rows=10000 loops=1)
                -> Nested loop inner join  (cost=15968 rows=109) (actual time=17.9..34 rows=10000 loops=1)
                    -> Nested loop inner join  (cost=15929 rows=109) (actual time=17.9..27.5 rows=10000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=17.9..18.2 rows=1000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0161..13.6 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.48 rows=0.0662) (actual time=0.00616..0.00881 rows=10 loops=1000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.48 rows=9.93) (actual time=0.00599..0.00753 rows=10 loops=1000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=503e-6..525e-6 rows=1 loops=10000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=696e-6..766e-6 rows=1 loops=10000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=546e-6..568e-6 rows=1 loops=10000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 5%부터 sm(range, PRIMARY)

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.277..0.5 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.276..0.494 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.271..0.402 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.263..0.344 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.256..0.272 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.245..0.254 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=560e-6..584e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=393e-6..463e-6 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=210e-6..234e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=727e-6..797e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=575e-6..599e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status) → 5%부터 sm(range, PRIMARY)

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.208..0.429 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.207..0.424 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.204..0.335 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.2..0.265 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.192..0.206 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.191..0.199 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=382e-6..451e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=200e-6..223e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=551e-6..575e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=685e-6..756e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=549e-6..572e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status) → 5%부터 sm(range, PRIMARY)

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4552 rows=0.333) (actual time=0.196..0.416 rows=100 loops=1)
    -> Nested loop inner join  (cost=4552 rows=0.333) (actual time=0.196..0.41 rows=100 loops=1)
        -> Nested loop inner join  (cost=4549 rows=6.67) (actual time=0.193..0.321 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=6.67) (actual time=0.191..0.256 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.183..0.198 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.182..0.19 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=381e-6..452e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=208e-6..232e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.265 rows=1) (actual time=518e-6..540e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=693e-6..762e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=547e-6..569e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 10000 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r1.am.member_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=4596 rows=0.333) (actual time=0.203..0.424 rows=100 loops=1)
    -> Nested loop inner join  (cost=4596 rows=0.333) (actual time=0.203..0.419 rows=100 loops=1)
        -> Nested loop inner join  (cost=4594 rows=6.67) (actual time=0.2..0.331 rows=100 loops=1)
            -> Nested loop inner join  (cost=4547 rows=133) (actual time=0.196..0.277 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=4500 rows=133) (actual time=0.193..0.208 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=4500 rows=10000) (actual time=0.193..0.201 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=536e-6..560e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=349e-6..420e-6 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=167e-6..192e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.251 rows=0.05) (actual time=682e-6..752e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.251 rows=1) (actual time=532e-6..557e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)
