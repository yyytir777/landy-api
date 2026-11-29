#!/usr/bin/env bash
# fail2ban 은 Amazon Linux 2023 기본 저장소에 있다(2023.6.20241010 부터, 1.1.0). 메타 패키지 `fail2ban` 은
# fail2ban-firewalld(firewalld)·fail2ban-sendmail 까지 끌어오므로 서버·클라이언트만 담긴 fail2ban-server 를 설치한다
# (의존성으로 nftables, python3-systemd 가 함께 온다). 설정과 기동은 nginx 설정이 반영된 뒤인
# postdeploy hook(30-configure-fail2ban.sh)이 맡는다. 기존 인스턴스에서는 설치 여부를 확인해 건너뛴다.
set -euo pipefail

if rpm --query fail2ban-server >/dev/null 2>&1; then
  echo "fail2ban is already installed."
  exit 0
fi

dnf install --assumeyes fail2ban-server
rpm --query fail2ban-server >/dev/null
echo "fail2ban installed."
