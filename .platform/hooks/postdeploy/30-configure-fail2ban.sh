#!/usr/bin/env bash
# fail2ban 설정을 번들(.platform/fail2ban)에서 /etc/fail2ban 으로 설치하고 서비스를 (재)기동한다.
# nginx 설정(.platform/nginx)이 /etc/nginx 에 반영된 뒤 실행돼야 하므로 postdeploy 다.
# 재시작 시 fail2ban 이 sqlite 에 남은 ban 을 actionban 으로 다시 적용해, 배포로 초기화된 map 파일이 복원된다.
set -euo pipefail

readonly SOURCE_ROOT="/var/app/current/.platform/fail2ban"
readonly TARGET_ROOT="/etc/fail2ban"
readonly BANNED_MAP="/etc/nginx/conf.d/landy_fail2ban_banned.map"

install -o root -g root -m 0644 "${SOURCE_ROOT}/jail.local" "${TARGET_ROOT}/jail.local"
install -o root -g root -m 0644 "${SOURCE_ROOT}/filter.d/landy-nginx-probe.conf" "${TARGET_ROOT}/filter.d/landy-nginx-probe.conf"
install -o root -g root -m 0644 "${SOURCE_ROOT}/action.d/landy-nginx-map.conf" "${TARGET_ROOT}/action.d/landy-nginx-map.conf"

if [[ ! -f "${BANNED_MAP}" ]]; then
  install -o root -g root -m 0644 /dev/null "${BANNED_MAP}"
fi

fail2ban-client --test >/dev/null

systemctl daemon-reload
systemctl enable fail2ban
systemctl restart fail2ban

for _ in $(seq 1 20); do
  if fail2ban-client status landy-nginx-probe >/dev/null 2>&1; then
    fail2ban-client status landy-nginx-probe
    echo "fail2ban configured and running."
    exit 0
  fi
  sleep 1
done

echo "fail2ban jail landy-nginx-probe did not come up." >&2
journalctl -u fail2ban --no-pager -n 50 >&2 || true
exit 1
