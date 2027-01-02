# 3단계: 100만 건, 미납률 10%에서 분포 3가지 (2027-01-02)

1·2단계에서 미납률 10%는 `recent`(최근일수록 많음)로만 쟀다. 힌트의 효과가 다른 분포에서도 나타나는지 확인했다.
잰 것은 후보 조회 SELECT뿐이다. 잠금, 알림 INSERT, 푸시는 재지 않았다.

## 요약

중앙값(초). 워밍업 1회를 버리고 3회 쟀다. 세 데이터 모두 100만 건, 정산당 10명, 미납 10만 건이다.

| 분포 | A 인덱스 제외, 힌트 없음 | B 힌트 없음 | C STRAIGHT_JOIN | D 둘 다(현재 코드) | E FORCE INDEX만 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1. recent: 최근일수록 많음 | 30초 초과로 중단 | 30초 초과로 중단 | 0.889 | 0.682 | 0.648 |
| 2. scattered: 전체 균등 | 30초 초과로 중단 | 30초 초과로 중단 | 0.777 | 0.750 | 0.761 |
| 3. clustered: 맨 끝에 연속 | 30초 초과로 중단 | 30초 초과로 중단 | 0.888 | 0.799 | 0.800 |

- 세 분포 모두 힌트가 없는 A와 B는 세 회차 전부 30초를 넘겼고, 힌트가 하나라도 있는 C·D·E는 모든 회차가 약 1초 안에 끝났다.
- **C·D·E의 우열은 이 측정으로 가릴 수 없다.** 회차별 값의 범위가 세 분포 모두 겹친다.

## 환경과 방법

- 로컬 Docker의 일회용 MySQL 8.4.13. Apple M5, macOS 26.6.2, Docker 29.6.1, VM은 CPU 10개·메모리 7.75GiB
- 저장소 커밋 `55f72765`. SQL은 매퍼 XML에서 꺼내 힌트만 바꿨다. 기준값과 MySQL 설정은 [2단계](./stage2-10m.md#환경과-방법)와 같다.
- A는 인덱스를 지우지 않고 B의 SQL에 `IGNORE INDEX (idx_settlement_members_request_status)`를 붙였다. 1단계의 A는 인덱스를
  `INVISIBLE`로 숨겨 쟀으므로 방법이 다르다.
- 커서 0에서 100건씩 0건이 나올 때까지 읽었고, 모든 조합에 1회 전체 30초 상한을 걸었다. 회차마다 조합 순서를 바꿨다.
- 세 데이터를 먼저 모두 시드한 뒤 하나씩 차례로 쟀다. 시드와 측정은 겹치지 않았다.
- 다섯 조합이 읽은 ID는 순서까지 대조했다. 중단된 A·B는 끝난 데까지만 대조했고 모두 같았다.
- **같은 호스트에서 다른 작업의 컨테이너가 CPU를 최대 1코어쯤 쓰고 있었다.** recent와 clustered 측정 직전에는 94%, 99%였고 scattered
  직전에는 0%였다. 절대 시간과 작은 차이에는 이 영향이 섞였을 수 있다.
- 1·2단계와 반복 방식, 데이터 크기, 호스트 상태가 다르므로 시간을 직접 비교하지 않는다.

## 분포 확인

세 데이터 모두 전체 1,000,000건, 미납 100,000건, 리마인더 대상 100,000건이다. 아래는 번호를 10등분한 구간별 미납 건수다.

| 분포 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 | 미납이 있는 정산 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| recent | 1,000 | 3,000 | 5,000 | 7,000 | 9,000 | 11,000 | 13,000 | 15,000 | 17,000 | 19,000 | 75,000 |
| scattered | 10,000 | 10,000 | 10,000 | 10,000 | 10,000 | 10,000 | 10,000 | 10,000 | 10,000 | 10,000 | 100,000 |
| clustered | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 100,000 | 10,000 |

## 실행 계획 비교

읽은 행 수는 커서 0의 `EXPLAIN ANALYZE` 실제 값이다. 계획 변화는 대상의 5% 간격으로 EXPLAIN한 결과다.

| 분포 | 조합 | 첫 호출에서 읽은 행 | 정렬 | 커서 위치별 첫 테이블 |
| --- | --- | --- | --- | --- |
| recent | A | 정산 100,000 + 구성원 약 75만 | 있음 | 정산 전체 읽기 → 95%부터 구성원 기본키 |
| recent | B | 정산 100,000 + 구성원 약 75만 | 있음 | 정산 전체 읽기 → 85%부터 미납 인덱스 |
| recent | C | 구성원 31,623 | 없음 | 구성원 기본키 → 30%부터 미납 인덱스 |
| scattered | A | 정산 100,000 + 구성원 약 100만 | 있음 | 정산 전체 읽기 |
| scattered | B | 정산 100,000 + 구성원 약 100만 | 있음 | 정산 전체 읽기 → 85%부터 미납 인덱스 |
| scattered | C | 구성원 1,000 | 없음 | 구성원 기본키 → 30%부터 미납 인덱스 |
| clustered | A, B | 정산 100,000 + 구성원 약 10만 | 있음 | 정산 전체 읽기 → 65%부터 구성원 기본키 |
| clustered | C | 구성원 900,100 | 없음 | 구성원 기본키 |
| 셋 모두 | D, E | 구성원 100 | 없음 | 미납 인덱스 |

미납 인덱스는 `idx_settlement_members_request_status`다.

## 인덱스 통계

| 분포 | 구성원 수 추정 | 미납 인덱스 `n_diff_pfx01` (표본) | 정산 수 추정 |
| --- | ---: | ---: | ---: |
| recent | 994,691 | 1 (3) | 98,892 |
| scattered | 994,919 | 1 (3) | 98,892 |
| clustered | 997,661 | 1 (3) | 98,892 |

## 해석

### 측정으로 확인한 것

| 비교 | recent | scattered | clustered |
| --- | --- | --- | --- |
| A→B: 인덱스 추가 | 둘 다 30초 초과 | 둘 다 30초 초과 | 둘 다 30초 초과 |
| B→C: 순서 고정 | 30초 초과 → 0.889초 | 30초 초과 → 0.777초 | 30초 초과 → 0.888초 |
| C→D: 순서 고정에 인덱스 강제 추가 | 0.889 → 0.682초, 범위 겹침 | 0.777 → 0.750초, 범위 겹침 | 0.888 → 0.799초, 범위 겹침 |
| B→E: 인덱스만 강제 | 30초 초과 → 0.648초 | 30초 초과 → 0.761초 | 30초 초과 → 0.800초 |
| E→D: 인덱스 강제에 순서 고정 추가 | 0.648 → 0.682초, 범위 겹침 | 0.761 → 0.750초, 범위 겹침 | 0.800 → 0.799초, 범위 겹침 |

- **인덱스만 추가해서는 30초 안에 끝나지 않았다.** 커서 0에서는 B도 인덱스를 쓰지 않고 A와 같은 계획을 골랐다. 30초 안에 끝난 호출 수도
  A와 B가 비슷했다. 둘 다 중단됐으므로 끝까지 읽을 때의 차이는 모른다.
- **힌트는 하나만 있어도 세 분포 모두에서 느린 계획을 막았다.** C와 E 모두 구성원 테이블부터 읽었고 정렬이 사라졌다.
- **인덱스 강제는 읽는 행을 줄였다.** 첫 호출에서 C는 분포에 따라 1,000~900,100행을 읽었고 D와 E는 늘 100행을 읽었다. clustered의 첫
  호출 중앙값은 C 225.88ms, D 0.97ms다. 다만 clustered의 C도
  첫 호출 뒤에는 미납만 이어지는 구간을 읽어서 전체 시간의 차이는 작았다.
- **순서 고정을 더한 효과는 보이지 않았다.** E와 D는 읽은 행과 첫 테이블이 같았다.
- **예상과 다른 결과: clustered의 A·B는 다른 분포보다 호출이 가벼웠지만 그래도 중단됐다.** 미납이 있는 정산이 1만 개뿐이라 구성원을 약
  10만 행만 읽었다. 30초에 끝난 호출은 147~176번으로 다른 분포(35~64번)보다 많았다.

### 보조 측정: C·D·E만 다시

회차별 편차가 커서, 같은 데이터와 방법으로 A·B만 빼고 이어서 한 번 더 쟀다. 위 표의 값은 바꾸지 않았다. 이때도 다른 컨테이너가 CPU를
87~99% 쓰고 있었다.

| 분포 | C 3회 (중앙값) | D 3회 (중앙값) | E 3회 (중앙값) |
| --- | --- | --- | --- |
| recent | 1.116 / 1.014 / 1.136 (1.116) | 0.874 / 0.877 / 1.016 (0.877) | 1.160 / 1.023 / 0.918 (1.023) |
| scattered | 0.934 / 0.878 / 0.800 (0.878) | 0.818 / 0.869 / 0.825 (0.825) | 0.899 / 1.013 / 0.848 (0.899) |
| clustered | 1.076 / 0.982 / 1.062 (1.062) | 0.653 / 0.996 / 0.891 (0.891) | 0.719 / 0.810 / 0.676 (0.719) |

- 같은 조합의 중앙값도 두 측정 사이에 최대 0.38초 달라졌다. 조합 사이의 차이보다 크다.
- D의 중앙값은 두 측정의 세 분포 모두에서 C보다 0.03~0.24초 작았다. 방향은 같지만 회차별 범위가 겹쳐 D가 빠르다고 단정하지 않는다.
- D와 E는 측정마다 순서가 바뀌었다.
- 커서 위치별 계획은 본 측정과 같았다.

### 결론

현재 코드(D)를 유지한다. 세 분포에서 모두 약 1초 안에 끝났고 계획이 바뀌지 않았다. 다만 가장 빠르다는 뜻은 아니고, 두 힌트가 모두
필요하다는 근거는 이번에도 나오지 않았다. `STRAIGHT_JOIN`이 `lockTargets`에 주는 영향은 재지 않았다.

### 추측 (확인하지 않음)

- B가 인덱스를 두고도 쓰지 않은 데에는 부정확한 통계가 영향을 줬을 수 있다. 미납은 10만 건인데 미납 인덱스의 추정 행 수는 세 분포 모두
  204,124건이었다.
- 회차별 편차는 호스트의 다른 부하 때문일 수 있다. 원인은 따로 확인하지 않았다.

### 한계

- 다른 컨테이너가 도는 로컬 값이라 운영의 절대 시간이 아니고, 0.3초 안팎의 차이는 우열로 읽을 수 없다.
- 전체 예상 시간은 끝난 호출의 평균에 필요한 호출 수를 곱한 **추정치이고 실제보다 크게 나올 수 있다.** 이전 측정에서 recent의 B는 추정
  438초였지만 상한 없이 잰 실측은 235.7초였다. 이번 A·B는 상한 없이 재지 않았다.
- 미납 행은 모두 리마인더 대상이다. 이미 보냈거나 탈퇴한 사람이 섞인 경우는 재지 않았다.
- `scattered`와 `clustered`의 미납률 10%는 100만 건에서만 쟀다. 1000만 건은 재지 않았다.

다시 재는 방법은 [README](../README.md)에 있다.

## 조건별 원본

### 1. recent: 최근일수록 많음

- DB `reminder_recent_1000000_r10`, 전체 1,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['COMPLETED', '25000'], ['REQUESTED', '75000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 1,000 (1) / 3,000 (3) / 5,000 (5) / 7,000 (7) / 9,000 (9) / 11,000 (11) / 13,000 (13) / 15,000 (15) / 17,000 (17) / 19,000 (19)
- 맥 잠자기: 0회, 측정 2027-01-02 19:44:50 ~ 19:49:06

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| A | 중단 | 중단 | 중단 | 30초 초과 | 43·48·63 / 1,001 | 613.516 | 611.78 | 30초 초과로 중단 | 약 614초 |
| B | 중단 | 중단 | 중단 | 30초 초과 | 41·63·64 / 1,001 | 472.408 | 557.98 | 30초 초과로 중단 | 약 473초 |
| C | 0.970 | 0.889 | 0.531 | 0.889 | 1,001 / 1,001 | 0.794 | 8.29 | 완료, 행 수 = 미납 건수 | - |
| D | 0.682 | 0.695 | 0.597 | 0.682 | 1,001 / 1,001 | 0.607 | 1.49 | 완료, 행 수 = 미납 건수 | - |
| E | 0.625 | 0.711 | 0.648 | 0.648 | 1,001 / 1,001 | 0.576 | 0.96 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): ABCDE → BCDEA → CDEAB → DEABC

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): A 29.615/29.449/29.660, B 29.908/29.762/29.897, C 0.865/0.794/0.472, D 0.608/0.612/0.531, E 0.557/0.626/0.577

#### A — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | reminder_recent_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### A — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=528..528 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=528..528 rows=100 loops=1)
        -> Stream results  (cost=16013 rows=5.46) (actual time=0.905..523 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16013 rows=5.46) (actual time=0.904..518 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15975 rows=109) (actual time=0.901..462 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15937 rows=109) (actual time=0.898..420 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.258..17.3 rows=75000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.217..10.2 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0662) (actual time=0.00426..0.00527 rows=1.33 loops=75000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00384..0.0048 rows=10 loops=75000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=324e-6..339e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=438e-6..485e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=335e-6..350e-6 rows=1 loops=100000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 95%부터 sm(range, PRIMARY)

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | reminder_recent_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=529..529 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=529..529 rows=100 loops=1)
        -> Stream results  (cost=16013 rows=5.46) (actual time=0.057..525 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16013 rows=5.46) (actual time=0.0567..520 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15975 rows=109) (actual time=0.0545..463 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15937 rows=109) (actual time=0.0526..421 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.0446..17.3 rows=75000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.00742..10.1 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0662) (actual time=0.00427..0.00529 rows=1.33 loops=75000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00386..0.00482 rows=10 loops=75000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=328e-6..343e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=438e-6..485e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=337e-6..352e-6 rows=1 loops=100000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 85%부터 sm(range, idx_settlement_members_request_status)

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 497606 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=102424 rows=16.6) (actual time=0.574..4.83 rows=100 loops=1)
    -> Nested loop inner join  (cost=102424 rows=16.6) (actual time=0.574..4.83 rows=100 loops=1)
        -> Nested loop inner join  (cost=102308 rows=332) (actual time=0.571..4.76 rows=100 loops=1)
            -> Nested loop inner join  (cost=102192 rows=332) (actual time=0.569..4.72 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=99871 rows=6630) (actual time=0.563..4.59 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=99871 rows=497606) (actual time=0.0242..3.47 rows=31623 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00115..0.00119 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=991e-6..0.00101 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=377e-6..389e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=518e-6..563e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=389e-6..405e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, PRIMARY) → 30%부터 sm(range, idx_settlement_members_request_status)

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=92904 rows=6.8) (actual time=0.253..0.436 rows=100 loops=1)
    -> Nested loop inner join  (cost=92904 rows=6.8) (actual time=0.253..0.432 rows=100 loops=1)
        -> Nested loop inner join  (cost=92856 rows=136) (actual time=0.251..0.375 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=136) (actual time=0.25..0.333 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.247..0.257 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.246..0.251 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=633e-6..677e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=520e-6..537e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=325e-6..339e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=437e-6..482e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=335e-6..353e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_recent_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_recent_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=93809 rows=6.8) (actual time=0.168..0.359 rows=100 loops=1)
    -> Nested loop inner join  (cost=93809 rows=6.8) (actual time=0.168..0.356 rows=100 loops=1)
        -> Nested loop inner join  (cost=93761 rows=136) (actual time=0.167..0.297 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=2721) (actual time=0.165..0.22 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.163..0.174 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.163..0.169 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=360e-6..374e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=635e-6..682e-6 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=511e-6..528e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=453e-6..499e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=355e-6..370e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)


### 2. scattered: 전체 균등

- DB `reminder_scattered_1000000_r10`, 전체 1,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['REQUESTED', '100000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10) / 10,000 (10)
- 맥 잠자기: 0회, 측정 2027-01-02 19:49:11 ~ 19:53:28

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| A | 중단 | 중단 | 중단 | 30초 초과 | 38·43·35 / 1,001 | 779.285 | 740.07 | 30초 초과로 중단 | 약 780초 |
| B | 중단 | 중단 | 중단 | 30초 초과 | 38·42·37 / 1,001 | 780.048 | 723.18 | 30초 초과로 중단 | 약 781초 |
| C | 0.731 | 0.777 | 0.943 | 0.777 | 1,001 / 1,001 | 0.681 | 1.67 | 완료, 행 수 = 미납 건수 | - |
| D | 0.859 | 0.750 | 0.590 | 0.750 | 1,001 / 1,001 | 0.660 | 0.87 | 완료, 행 수 = 미납 건수 | - |
| E | 0.760 | 0.761 | 0.890 | 0.761 | 1,001 / 1,001 | 0.670 | 0.64 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): ABCDE → BCDEA → CDEAB → DEABC

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): A 29.613/29.455/29.272, B 29.792/29.979/28.862, C 0.642/0.682/0.795, D 0.746/0.661/0.516, E 0.655/0.671/0.773

#### A — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | reminder_scattered_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### A — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=992..992 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=992..992 rows=100 loops=1)
        -> Stream results  (cost=16015 rows=5.46) (actual time=0.126..983 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16015 rows=5.46) (actual time=0.104..974 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15976 rows=109) (actual time=0.0944..930 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15938 rows=109) (actual time=0.0905..903 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.0213..37.3 rows=100000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0189..22.1 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.0083..0.00852 rows=1 loops=100000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00612..0.00778 rows=10 loops=100000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=118e-6..139e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=238e-6..308e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=89.1e-6..111e-6 rows=1 loops=100000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL)

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | reminder_scattered_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=875..875 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=875..875 rows=100 loops=1)
        -> Stream results  (cost=16015 rows=5.46) (actual time=0.0469..867 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16015 rows=5.46) (actual time=0.0462..860 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15976 rows=109) (actual time=0.0428..820 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15938 rows=109) (actual time=0.0397..796 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=0.0203..29.3 rows=100000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0192..16.3 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0663) (actual time=0.00735..0.00755 rows=1 loops=100000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.94) (actual time=0.00536..0.00689 rows=10 loops=100000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=97.4e-6..117e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=211e-6..276e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=77.3e-6..97.8e-6 rows=1 loops=100000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 85%부터 sm(range, idx_settlement_members_request_status)

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 497459 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=102395 rows=16.6) (actual time=0.138..0.579 rows=100 loops=1)
    -> Nested loop inner join  (cost=102395 rows=16.6) (actual time=0.137..0.573 rows=100 loops=1)
        -> Nested loop inner join  (cost=102279 rows=332) (actual time=0.126..0.505 rows=100 loops=1)
            -> Nested loop inner join  (cost=102163 rows=332) (actual time=0.111..0.469 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=99842 rows=6632) (actual time=0.0576..0.306 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=99842 rows=497459) (actual time=0.0408..0.22 rows=1000 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=0.00144..0.0015 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=0.00123..0.00125 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=220e-6..241e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=456e-6..524e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=185e-6..205e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, PRIMARY) → 30%부터 sm(range, idx_settlement_members_request_status)

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=92904 rows=6.8) (actual time=0.251..0.43 rows=100 loops=1)
    -> Nested loop inner join  (cost=92904 rows=6.8) (actual time=0.25..0.424 rows=100 loops=1)
        -> Nested loop inner join  (cost=92856 rows=136) (actual time=0.247..0.383 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=136) (actual time=0.244..0.359 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.237..0.253 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.236..0.245 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=872e-6..934e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=698e-6..722e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=90.6e-6..117e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=241e-6..308e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=97.5e-6..117e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_scattered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=93809 rows=6.8) (actual time=0.189..0.371 rows=100 loops=1)
    -> Nested loop inner join  (cost=93809 rows=6.8) (actual time=0.188..0.366 rows=100 loops=1)
        -> Nested loop inner join  (cost=93761 rows=136) (actual time=0.186..0.325 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=2721) (actual time=0.182..0.218 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.179..0.194 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.178..0.187 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=98e-6..119e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=878e-6..943e-6 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=598e-6..620e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=231e-6..296e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=95.9e-6..116e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)


### 3. clustered: 맨 끝에 연속

- DB `reminder_clustered_1000000_r10`, 전체 1,000,000건, 미납 100,000건, 그중 리마인더 대상 100,000건
- 정산당 구성원 수(인원, 정산 수): [['10', '100000']], 정산 상태: [['COMPLETED', '90000'], ['REQUESTED', '10000']]
- 번호 10등분 구간별 미납 건수(미납률 %): 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 0 (0) / 100,000 (100)
- 맥 잠자기: 0회, 측정 2027-01-02 19:53:33 ~ 19:57:51

| 조합 | 1회(초) | 2회(초) | 3회(초) | 중앙값(초) | 끝난 호출 수 / 필요 | 끝난 호출 평균(ms) | 첫 100건 중앙값(ms) | 중단 여부 | 전체 예상(추정치) |
| --- | ---: | ---: | ---: | ---: | --- | ---: | ---: | --- | --- |
| A | 중단 | 중단 | 중단 | 30초 초과 | 161·147·164 / 1,001 | 184.970 | 205.74 | 30초 초과로 중단 | 약 185초 |
| B | 중단 | 중단 | 중단 | 30초 초과 | 176·148·148 / 1,001 | 201.530 | 190.73 | 30초 초과로 중단 | 약 202초 |
| C | 0.861 | 1.015 | 0.888 | 0.888 | 1,001 / 1,001 | 0.785 | 225.88 | 완료, 행 수 = 미납 건수 | - |
| D | 0.648 | 0.896 | 0.799 | 0.799 | 1,001 / 1,001 | 0.706 | 0.97 | 완료, 행 수 = 미납 건수 | - |
| E | 0.588 | 0.800 | 0.915 | 0.800 | 1,001 / 1,001 | 0.706 | 0.89 | 완료, 행 수 = 미납 건수 | - |

실행 순서(워밍업 → 3회): ABCDE → BCDEA → CDEAB → DEABC

호출 사이 `SET SESSION` 왕복을 뺀 SELECT 시간 합(초, 3회): A 29.780/29.814/29.914, B 29.842/29.826/29.867, C 0.772/0.910/0.786, D 0.577/0.781/0.707, E 0.525/0.707/0.809

#### A — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member | uq_settlement_members_member | 8 | reminder_clustered_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### A — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=290..290 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=290..290 rows=100 loops=1)
        -> Stream results  (cost=16031 rows=5.48) (actual time=25.6..284 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16031 rows=5.48) (actual time=25.6..277 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15992 rows=110) (actual time=25.6..191 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15954 rows=110) (actual time=25.6..125 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=25.5..29 rows=10000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0456..22.8 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0665) (actual time=0.00626..0.0091 rows=10 loops=10000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.97) (actual time=0.00607..0.00781 rows=10 loops=10000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=515e-6..536e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=670e-6..738e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=527e-6..548e-6 rows=1 loops=100000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 65%부터 sm(range, PRIMARY)

#### B — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | s | NULL | ALL | PRIMARY | NULL | NULL | NULL | 98892 | 1.67 | Using where; Using temporary; Using filesort |
| 1 | SIMPLE | sm | NULL | ref | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | uq_settlement_members_member | 8 | reminder_clustered_1000000_r10.s.settlement_id | 9 | 0.67 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### B — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (actual time=277..277 rows=100 loops=1)
    -> Sort: sm.settlement_member_id, limit input to 100 row(s) per chunk  (actual time=277..277 rows=100 loops=1)
        -> Stream results  (cost=16031 rows=5.48) (actual time=16.6..271 rows=100000 loops=1)
            -> Nested loop inner join  (cost=16031 rows=5.48) (actual time=16.6..263 rows=100000 loops=1)
                -> Nested loop inner join  (cost=15992 rows=110) (actual time=16.6..178 rows=100000 loops=1)
                    -> Nested loop inner join  (cost=15954 rows=110) (actual time=16.6..113 rows=100000 loops=1)
                        -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=10202 rows=1648) (actual time=16.5..19.9 rows=10000 loops=1)
                            -> Table scan on s  (cost=10202 rows=98892) (actual time=0.0288..14.2 rows=100000 loops=1)
                        -> Filter: ((sm.request_status = 'PENDING') and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=2.49 rows=0.0665) (actual time=0.00595..0.00879 rows=10 loops=10000)
                            -> Index lookup on sm using uq_settlement_members_member (settlement_id=s.settlement_id), with index condition: (sm.settlement_member_id > 0)  (cost=2.49 rows=9.97) (actual time=0.00577..0.0075 rows=10 loops=10000)
                    -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=513e-6..533e-6 rows=1 loops=100000)
                -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=664e-6..731e-6 rows=1 loops=100000)
                    -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=523e-6..544e-6 rows=1 loops=100000)
```

커서 위치별 첫 테이블: 0%부터 s(ALL, NULL) → 65%부터 sm(range, PRIMARY)

#### C — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | PRIMARY,uq_settlement_members_member,fk_settlement_members_appointment_member,idx_settlement_members_request_status | PRIMARY | 8 | NULL | 498830 | 1.33 | Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### C — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=102678 rows=16.6) (actual time=209..210 rows=100 loops=1)
    -> Nested loop inner join  (cost=102678 rows=16.6) (actual time=209..210 rows=100 loops=1)
        -> Nested loop inner join  (cost=102561 rows=332) (actual time=209..209 rows=100 loops=1)
            -> Nested loop inner join  (cost=102445 rows=332) (actual time=209..209 rows=100 loops=1)
                -> Filter: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0) and (sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=100118 rows=6650) (actual time=209..209 rows=100 loops=1)
                    -> Index range scan on sm using PRIMARY over (0 < settlement_member_id)  (cost=100118 rows=498830) (actual time=0.034..163 rows=900100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=398e-6..459e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=239e-6..258e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=473e-6..491e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=659e-6..722e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=524e-6..542e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, PRIMARY)

#### D — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### D — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=92904 rows=6.8) (actual time=0.289..0.566 rows=100 loops=1)
    -> Nested loop inner join  (cost=92904 rows=6.8) (actual time=0.288..0.561 rows=100 loops=1)
        -> Nested loop inner join  (cost=92856 rows=136) (actual time=0.284..0.452 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=136) (actual time=0.28..0.367 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.271..0.291 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.27..0.281 rows=100 loops=1)
                -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=462e-6..523e-6 rows=1 loops=100)
                    -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=237e-6..256e-6 rows=1 loops=100)
            -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.251 rows=1) (actual time=717e-6..736e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=912e-6..973e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=732e-6..751e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

#### E — EXPLAIN (커서 0)

| id | select_type | table | partitions | type | possible_keys | key | key_len | ref | rows | filtered | Extra |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | SIMPLE | sm | NULL | range | idx_settlement_members_request_status | idx_settlement_members_request_status | 9 | NULL | 204124 | 1.33 | Using index condition; Using where |
| 1 | SIMPLE | am | NULL | eq_ref | PRIMARY,fk_appointment_members_member | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.appointment_member_id | 1 | 100.0 | NULL |
| 1 | SIMPLE | s | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.sm.settlement_id | 1 | 5.0 | Using where |
| 1 | SIMPLE | m | NULL | eq_ref | PRIMARY | PRIMARY | 8 | reminder_clustered_1000000_r10.am.member_id | 1 | 5.0 | Using where |

#### E — EXPLAIN ANALYZE (커서 0)

```text
-> Limit: 100 row(s)  (cost=93809 rows=6.8) (actual time=0.26..0.47 rows=100 loops=1)
    -> Nested loop inner join  (cost=93809 rows=6.8) (actual time=0.26..0.465 rows=100 loops=1)
        -> Nested loop inner join  (cost=93761 rows=136) (actual time=0.256..0.379 rows=100 loops=1)
            -> Nested loop inner join  (cost=92808 rows=2721) (actual time=0.252..0.328 rows=100 loops=1)
                -> Filter: ((sm.deleted_at is null) and (sm.reminder_count < 3) and ((sm.last_reminded_at is null) or (sm.last_reminded_at < TIMESTAMP'2004-06-13 00:00:00')))  (cost=91856 rows=2721) (actual time=0.247..0.264 rows=100 loops=1)
                    -> Index range scan on sm using idx_settlement_members_request_status over (request_status = 'PENDING' AND 0 < settlement_member_id), with index condition: ((sm.request_status = 'PENDING') and (sm.settlement_member_id > 0))  (cost=91856 rows=204124) (actual time=0.246..0.257 rows=100 loops=1)
                -> Single-row index lookup on am using PRIMARY (appointment_member_id=sm.appointment_member_id)  (cost=0.25 rows=1) (actual time=492e-6..512e-6 rows=1 loops=100)
            -> Filter: ((s.settlement_status = 'REQUESTED') and (s.deleted_at is null) and (s.created_at < TIMESTAMP'2004-06-13 00:00:00'))  (cost=0.25 rows=0.05) (actual time=330e-6..398e-6 rows=1 loops=100)
                -> Single-row index lookup on s using PRIMARY (settlement_id=sm.settlement_id)  (cost=0.25 rows=1) (actual time=154e-6..172e-6 rows=1 loops=100)
        -> Filter: ((m.member_status = 'ACTIVE') and (m.deleted_at is null))  (cost=0.25 rows=0.05) (actual time=672e-6..737e-6 rows=1 loops=100)
            -> Single-row index lookup on m using PRIMARY (member_id=am.member_id)  (cost=0.25 rows=1) (actual time=525e-6..545e-6 rows=1 loops=100)
```

커서 위치별 첫 테이블: 0%부터 sm(range, idx_settlement_members_request_status)

