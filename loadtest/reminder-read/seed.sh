#!/usr/bin/env bash
# 사용법: ./seed.sh <분포> <전체 행 수> <미납률%>   예: ./seed.sh recent 10000000 1
#   분포: clustered(맨 끝에 연속) | scattered(전체 균등) | recent(최근일수록 많음)
# DB 이름은 reminder_<분포>_<전체>_r<미납률>. 이미 있으면 지우지 않고 멈춘다.
# 1000만 건은 약 4분, 디스크 약 4.5GB가 든다.
set -euo pipefail
cd "$(dirname "$0")"
dist="${1:?분포: clustered | scattered | recent}"
total="${2:?전체 행 수}"
rate="${3:?미납률(%), 정수}"
due=$(( total * rate / 100 ))
db="reminder_${dist}_${total}_r${rate}"
migrations="$(cd ../../backend/src/main/resources/db/migration && pwd)"

docker compose up -d --wait
container="$(docker compose ps -q mysql)"
mysql_root() { docker exec -i -e MYSQL_PWD=perf "$container" mysql --default-character-set=utf8mb4 -uroot "$@"; }

if [ -n "$(mysql_root -Ne "SHOW DATABASES LIKE '$db'")" ]; then
  echo "$db 이미 있습니다. 다시 만들려면 먼저 지우세요." >&2
  exit 1
fi
mysql_root -e "CREATE DATABASE \`$db\`"
# 스키마는 저장소의 Flyway 마이그레이션 그대로 올린다.
docker run --rm --network "container:$container" -v "$migrations:/flyway/sql:ro" flyway/flyway:12 \
  -url="jdbc:mysql://127.0.0.1:3306/$db?allowPublicKeyRetrieval=true&useSSL=false" \
  -user=root -password=perf -locations=filesystem:/flyway/sql migrate -q

SECONDS=0
{ echo "SET @dist = '$dist', @paid = $(( total - due )), @due = $due;"; cat seed.sql; } | mysql_root "$db" -t
echo "$db 시드 완료: ${SECONDS}초"
