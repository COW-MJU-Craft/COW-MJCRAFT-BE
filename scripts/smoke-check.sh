#!/usr/bin/env bash
# 배포·롤백 후 확인. deploy.yml / deploy-dev.yml / rollback.yml이 함께 쓴다.
#
#   scripts/smoke-check.sh <BASE_URL> <EXPECTED_SHA>
#
# 두 가지를 모두 만족해야 통과한다.
#   1) /api/projects 가 실제 JSON을 준다 — HTTP 200만 보면 안 된다. 프런트 도메인은
#      SPA fallback이 모든 경로에 200 HTML을 돌려준다.
#   2) /actuator/info 의 sha 가 EXPECTED_SHA 와 같다 — 1)만 보면 새 컨테이너가 기동에
#      실패해 이전 컨테이너가 그대로 응답하는 경우에도 통과해 버린다.
#
# ALLOW_MISSING_SHA=1 (롤백 전용): /actuator/info 에 sha 가 아예 없으면 1)만으로 통과시킨다.
# sha 를 내보내기 전에 빌드된 옛 이미지로 되돌릴 때 필요하다. sha 가 있는데 다르면
# (아직 이전 컨테이너가 응답 중) 계속 기다린다.
#
# SMOKE_ATTEMPTS(기본 20) × SMOKE_INTERVAL(기본 15초) 동안 재시도한다.
set -u

BASE_URL="${1:?BASE_URL이 필요하다}"
EXPECTED_SHA="${2:?EXPECTED_SHA가 필요하다}"
ATTEMPTS="${SMOKE_ATTEMPTS:-20}"
INTERVAL="${SMOKE_INTERVAL:-15}"
ALLOW_MISSING_SHA="${ALLOW_MISSING_SHA:-0}"

echo "smoke target: ${BASE_URL}"
echo "expected sha: ${EXPECTED_SHA}"

for i in $(seq 1 "$ATTEMPTS"); do
  sleep "$INTERVAL"

  body=$(curl -s --max-time 10 "${BASE_URL}/api/projects" || echo "")
  if ! echo "$body" | grep -q '"resultType":"SUCCESS"'; then
    echo "attempt ${i}/${ATTEMPTS}: 아직 JSON 응답 아님"
    continue
  fi

  info=$(curl -s --max-time 10 "${BASE_URL}/actuator/info" || echo "")
  deployed_sha=$(echo "$info" | grep -o '"sha":"[^"]*"' | cut -d'"' -f4)

  if [ "$deployed_sha" = "$EXPECTED_SHA" ]; then
    echo "attempt ${i}/${ATTEMPTS}: OK (배포된 sha=${deployed_sha})"
    exit 0
  fi
  if [ -z "$deployed_sha" ] && [ "$ALLOW_MISSING_SHA" = "1" ]; then
    echo "::warning::/actuator/info에 sha가 없다 — sha를 내보내기 전에 빌드된 이미지로 보고 JSON 응답만으로 통과시킨다."
    exit 0
  fi
  echo "attempt ${i}/${ATTEMPTS}: API는 응답하나 sha 불일치 (배포됨=${deployed_sha:-없음}, 기대값=${EXPECTED_SHA})"
done

echo "::error::smoke check 실패 — $((ATTEMPTS * INTERVAL))초 안에 기대한 커밋(${EXPECTED_SHA})으로 확인되지 않음"
exit 1
