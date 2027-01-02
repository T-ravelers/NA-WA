#!/usr/bin/env bash
# 사용법: ./measure.sh <DB 이름>
# findCandidateIds를 조합 A·B·C·D·E로 잰다. 1회 전체 30초 상한, 워밍업 1회 + 3회, 회차마다 순서 변경.
# SQL은 저장소 매퍼 XML에서 직접 꺼내고 힌트만 바꾼다(매퍼는 읽기만 한다).
# 결과 원본은 out/<DB>-<시각>.jsonl(커밋하지 않음), 표는 report.py가 만든다.
set -euo pipefail
cd "$(dirname "$0")"
db="${1:?DB 이름}"
container="$(docker compose ps -q mysql)"
[ -n "$container" ] || { echo 'MySQL이 꺼져 있습니다. docker compose up -d --wait' >&2; exit 1; }
mkdir -p out
out="out/${db}-$(date +%Y%m%d-%H%M%S).jsonl"
cfg="$(mktemp)"
python3 - "$db" > "$cfg" <<'PY'
import json, re, sys
import xml.etree.ElementTree as ET
root = ET.parse('../../backend/src/main/resources/me/nawa/notification/mapper/SettlementReminderMapper.xml').getroot()
frag = {e.get('id'): ''.join(e.itertext()) for e in root.findall('sql')}
q = next(e for e in root.findall('select') if e.get('id') == 'findCandidateIds')
sql = (q.text or '') + ''.join(frag[c.get('refid')] + (c.tail or '') for c in q)
for k, v in {'criteria.maxCount': '3', 'criteria.remindedBefore': "'2004-06-13 00:00:00'",
             'criteria.firstBefore': "'2004-06-13 00:00:00'", 'afterId': '{after}', 'limit': '100'}.items():
    sql = sql.replace('#{%s}' % k, v)
d = ' '.join(sql.split())
force = ' FORCE INDEX (idx_settlement_members_request_status)'
assert '#{' not in d and d.count(force) == 1 and d.count('STRAIGHT_JOIN') == 3, d
c = d.replace(force, '')
e = d.replace('STRAIGHT_JOIN', 'JOIN')
b = c.replace('STRAIGHT_JOIN', 'JOIN')
a = d.replace(force, force.replace('FORCE', 'IGNORE')).replace('STRAIGHT_JOIN', 'JOIN')  # 인덱스는 두고 못 쓰게만 한다
print(json.dumps({'db': sys.argv[1], 'combos': {'A': a, 'B': b, 'C': c, 'D': d, 'E': e}}))
PY
host_stats() {  # 다른 컨테이너가 CPU를 쓰면 값이 흔들리므로 측정 앞뒤 상태를 남긴다
  docker stats --no-stream --format '{{json .}}' | python3 -c 'import json,sys
print("@@"+json.dumps({"k":"stats","when":sys.argv[1],"rows":[[d["Name"],d["CPUPerc"],d["MemUsage"]] for d in map(json.loads,sys.stdin)]}))' "$1"
}
docker cp -q "$cfg" "$container:/tmp/reminder-read.json"
docker cp -q measure.py "$container:/tmp/reminder-read.py"
{ echo "@@$(python3 -c 'import json,sys;print(json.dumps({"k":"sql","combos":json.load(open(sys.argv[1]))["combos"]}))' "$cfg")"
  echo "@@{\"k\":\"limits\",\"cpu_mem\":\"$(docker inspect -f '{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}}' "$container")\"}"
  host_stats before
  started="$(date '+%Y-%m-%d %H:%M:%S')"
  # 맥이 잠들면 벽시계만 흘러 값이 부풀어 오른다. 깨어 있게 붙잡고, 그래도 잠든 횟수를 결과에 남긴다.
  caffeinate -dis docker exec "$container" mysqlsh --no-defaults --py -f /tmp/reminder-read.py
  ended="$(date '+%Y-%m-%d %H:%M:%S')"
  host_stats after
  n="$(pmset -g log | awk -v s="$started" -v e="$ended" '($1" "$2)>=s && ($1" "$2)<=e && $4=="Sleep"' | wc -l | tr -d ' ')"
  echo "@@{\"k\":\"sleep\",\"from\":\"$started\",\"to\":\"$ended\",\"count\":$n}"
} 2>&1 | tee "$out.log" | sed -n 's/^@@//p' > "$out"
rm -f "$cfg"
echo "저장: $out"
