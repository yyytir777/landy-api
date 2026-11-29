#!/usr/bin/env bash
set -euo pipefail

# EB 전용 인스턴스에서 Java의 비동기·Batch 저장을 기다린 뒤 플랫폼의 원래 정리도 수행한다.
readonly PLATFORM_STOP_COMMAND="/opt/elasticbeanstalk/config/private/eb-docker-stop"
stop_status=0
container_ids="$(docker ps --quiet --filter label=com.landy.service=backend)" || stop_status=$?
if (( stop_status == 0 )) && [[ -n "$container_ids" ]]; then
  mapfile -t containers <<< "$container_ids"
  docker stop --timeout 180 "${containers[@]}" || stop_status=$?
fi

# 이 플랫폼의 원래 stop은 Go 실행 파일이다. 컨테이너 제거 등 내부 정리를 재구현하지 않는다.
# docker stop이 실패해도 플랫폼의 정리 경로는 실행한다.
cleanup_status=0
"${PLATFORM_STOP_COMMAND}" || cleanup_status=$?
if (( stop_status != 0 )); then
  exit "$stop_status"
fi
exit "$cleanup_status"
