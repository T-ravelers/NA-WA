# 리마인더 후보 조회 측정

미납 리마인더의 후보 조회(`SettlementReminderMapper.findCandidateIds`)만 큰 데이터에서 재는 도구입니다.
잠금, 알림 INSERT, 푸시는 재지 않습니다. 결과와 해석은
[NOTIFICATION_API.md의 "미납자 조회 측정"](../../backend/docs/NOTIFICATION_API.md#미납자-조회-측정)에 있고,
여기에는 실행 절차만 둡니다. k6 스택과는 별개이고 CI에서 돌지 않습니다.

## 실행

Docker와 Python 3가 필요하고 macOS에서만 돕니다(`caffeinate`, `pmset`을 씁니다). 이 폴더에서 실행합니다.

```shell
./seed.sh recent 1000000 10                     # 분포, 전체 행 수, 미납률(%)
./measure.sh reminder_recent_1000000_r10        # A·B·C·D·E 비교
python3 report.py out/<결과 파일>.jsonl          # 마크다운 표와 EXPLAIN 원문

docker compose down -v                          # 다 쓰면 볼륨째 삭제
```

MySQL은 `127.0.0.1:33611`에 일회용으로 뜹니다. 1000만 건은 시드에 약 4분, 디스크 약 4.5GB가 듭니다.
같은 이름의 DB가 있으면 시드는 지우지 않고 멈춥니다.

| 분포 | 미납 행 위치 |
| --- | --- |
| `recent` | 번호가 클수록 많음. 미납 확률이 0에서 미납률의 2배까지 직선으로 오름(미납률 50% 이하만) |
| `scattered` | 전체에 고르게 |
| `clustered` | 맨 끝에 연속으로 |

## 재는 방법

- SQL은 매퍼 XML에서 꺼내 힌트만 바꿉니다. 매퍼를 고치면 측정하는 쿼리도 따라 바뀝니다.

| 조합 | 힌트 |
| --- | --- |
| A | `IGNORE INDEX` (미납 인덱스를 못 쓰게 함. 인덱스는 지우지 않음) |
| B | 없음 |
| C | `STRAIGHT_JOIN` |
| D | `STRAIGHT_JOIN` + `FORCE INDEX` (현재 코드) |
| E | `FORCE INDEX` |

- 커서 0에서 100건씩 0건이 나올 때까지 읽습니다. 워밍업 1회를 버리고 3회 재며, 회차마다 조합 순서를 바꿉니다.
- 1회 전체를 30초로 제한합니다. 넘으면 "30초 초과로 중단"으로 적고 그때까지 끝난 호출만 셉니다.
- 끝까지 돈 조합의 행 수가 미납 건수와 다르거나, 조합끼리 읽은 행이 다르면 `report.py`가 실패합니다.
- 회차마다 디스크에서 읽은 횟수(`Innodb_buffer_pool_reads`)와 전체 읽기 요청 수, 미리 읽기를 포함한 페이지 수도 남깁니다.
- 측정 앞뒤의 `docker stats`는 `out/`의 원본에만 남습니다. 다른 컨테이너 이름이 들어 있어 커밋하지 않습니다.

## 결과 원본

- [1단계: 100만 건, 미납률 1·10·30%](./results/stage1-1m.md)
- [2단계: 1000만 건과 분포 3가지](./results/stage2-10m.md)
- [3단계: 100만 건, 미납률 10%에서 분포 3가지](./results/stage3-1m-distributions.md)
- [4단계: 100만 건, 미납률 1%에서 분포 3가지](./results/stage4-1m-1pct.md)

1단계는 이 도구의 이전 판(저장 프로시저 반복, 시간 상한 없음)으로 쟀습니다. 그때의 A는 미납 인덱스를 `INVISIBLE`로 숨겨 쟀고,
지금 도구의 A는 `IGNORE INDEX`를 붙여 재므로 방법이 다릅니다. 2단계에서는 A를 재지 않았습니다.
