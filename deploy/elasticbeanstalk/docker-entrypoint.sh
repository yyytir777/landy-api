#!/bin/sh
set -eu

# EB의 secret-backed 환경값은 이미지 빌드 후 컨테이너 기동 시에만 파일로 만든다.
if [ -n "${FIREBASE_SERVICE_ACCOUNT_JSON:-}" ]; then
  umask 077
  mkdir -p /tmp/landy
  printf '%s' "$FIREBASE_SERVICE_ACCOUNT_JSON" > /tmp/landy/firebase-service-account.json
  export FIREBASE_SERVICE_ACCOUNT_PATH=file:/tmp/landy/firebase-service-account.json
  unset FIREBASE_SERVICE_ACCOUNT_JSON
else
  # Spring이 허용하는 공백 포함 목록(local, prod)에서도 prod 자격증명을 반드시 확인한다.
  profiles="$(printf '%s' "${SPRING_PROFILES_ACTIVE:-}" | tr -d '[:space:]')"
  case ",${profiles}," in
    *,prod,*)
      echo 'FIREBASE_SERVICE_ACCOUNT_JSON is required for the prod container.' >&2
      exit 1
      ;;
  esac
fi

# GC 파일에는 자격 증명이 없으며 호스트의 Alloy가 회전 후에도 읽을 수 있어야 한다.
umask 022
mkdir -p /app/gc /app/logs
# exec로 Java가 PID 1이 되어 Docker의 SIGTERM을 직접 받는다.
# JAVA_TOOL_OPTIONS/JDK_JAVA_OPTIONS는 JVM이 읽으므로 shell eval이나 임의 옵션 분해를 하지 않는다.
exec java -Duser.timezone=Asia/Seoul \
  '-Xlog:gc*=info:file=/app/gc/gc.log:utctime,uptime,level,tags:filecount=5,filesize=10M' \
  -jar /app/app.jar "$@"
