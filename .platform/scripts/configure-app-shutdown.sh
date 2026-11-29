#!/usr/bin/env bash
set -euo pipefail

readonly APP_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
readonly UNIT="eb-docker.service"
readonly SYSTEMD_DIR="${LANDY_SYSTEMD_DIR:-/etc/systemd/system}"
readonly STOP_COMMAND="/usr/local/bin/landy-stop-container"

# Docker EB의 unit 매핑이 달라지면 추측한 unit에 설정을 쓰고 성공하지 않는다.
part_of="$(systemctl show "$UNIT" --property=PartOf --value)"
exec_start="$(systemctl show "$UNIT" --property=ExecStart --value)"
exec_stop="$(systemctl show "$UNIT" --property=ExecStop --value)"
if [[ " $part_of " != *" aws-eb.target "* || " $part_of " != *" docker.service "* || \
  "$exec_start" != *"/opt/elasticbeanstalk/bin/ebdockerstart"* || \
  ( "$exec_stop" != *"/opt/elasticbeanstalk/config/private/eb-docker-stop"* && "$exec_stop" != *"${STOP_COMMAND}"* ) ]]; then
  echo "${UNIT} is not the Elastic Beanstalk Docker application unit; verify the platform mapping." >&2
  exit 1
fi

container_ids="$(docker ps --quiet --filter label=com.landy.service=backend)"
containers=()
if [[ -n "$container_ids" ]]; then
  mapfile -t containers <<< "$container_ids"
fi
if (( ${#containers[@]} != 1 )); then
  echo "Expected one running Landy container, found ${#containers[@]}." >&2
  exit 1
fi

# postdeploy에서 설치한다. 최초 생성에는 종료할 이전 컨테이너가 없고 이후 EB stop은 이 ExecStop을 따른다.
install -o root -g root -m 0755 "$APP_ROOT/.platform/scripts/stop-app-container.sh" "$STOP_COMMAND"
install -d -m 0755 "${SYSTEMD_DIR}/${UNIT}.d"
install -m 0644 "$APP_ROOT/.platform/systemd/${UNIT}.d/10-graceful-shutdown.conf" \
  "${SYSTEMD_DIR}/${UNIT}.d/10-graceful-shutdown.conf"
systemctl daemon-reload

actual_timeout="$(systemctl show "$UNIT" --property=TimeoutStopUSec --value)"
actual_stop="$(systemctl show "$UNIT" --property=ExecStop --value)"
after="$(systemctl show "$UNIT" --property=After --value)"
if [[ "$actual_timeout" != "3min 10s" && "$actual_timeout" != "190s" ]] || \
  [[ "$actual_stop" != *"${STOP_COMMAND}"* || " $after " != *" docker.service "* ]]; then
  echo "${UNIT} must stop the Landy container with 180s grace before Docker; check its effective unit." >&2
  exit 1
fi
