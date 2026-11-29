#!/bin/sh

set -eu

app_jar=''
for candidate in /app/libs/*.jar; do
  [ -f "$candidate" ] || continue
  case "$candidate" in
    *-plain.jar) continue ;;
  esac
  if [ -n "$app_jar" ]; then
    echo "실행 JAR이 여러 개입니다. landy-apis/build/libs의 오래된 JAR을 정리해 주세요." >&2
    exit 1
  fi
  app_jar="$candidate"
done

if [ -z "$app_jar" ]; then
  echo "실행할 Spring Boot JAR이 없습니다. 먼저 ./gradlew :landy-apis:bootJar를 실행해 주세요." >&2
  exit 1
fi

# Compose가 선택 입력을 빈 문자열로 전달해도 local 프로파일의 프로세스별 임시 서명키를 사용한다.
if [ -z "${MESSAGE_TRANSLATION_SIGNING_SECRET:-}" ]; then
  unset MESSAGE_TRANSLATION_SIGNING_SECRET
fi

exec java -Duser.timezone=Asia/Seoul -jar "$app_jar"
