#!/usr/bin/env bash
# 환경 설정 배포가 Nginx map을 초기화해도 기존 ban을 다시 적용한다.
set -euo pipefail
exec bash .platform/hooks/postdeploy/30-configure-fail2ban.sh
