#!/usr/bin/env bash
set -euo pipefail

# 이미지의 실행 UID와 일치시켜 컨테이너 쓰기와 호스트 Alloy 읽기를 함께 허용한다.
install -d -m 0755 /var/log/landy
install -d -o 10001 -g 10001 -m 0755 /var/log/landy/gc
