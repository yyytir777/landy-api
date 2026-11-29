# JAR과 추출 레이어는 CPU와 무관하므로 빌드는 실행 호스트의 아키텍처에서 수행하고 실행 이미지에만 대상 플랫폼을 적용한다.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS builder
WORKDIR /build
# 실행 JAR은 빌드 단계 안에서 만든다. Gradle 캐시는 실행 이미지에 복사하지 않는다.
COPY gradlew build.gradle.kts settings.gradle.kts libs.versions.toml ./
COPY gradle/ gradle/
COPY landy-apis/ landy-apis/
COPY landy-admin/ landy-admin/
COPY landy-batch/ landy-batch/
COPY modules/ modules/
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon :landy-apis:bootJar && cp landy-apis/build/libs/landy-apis-*.jar app.jar
# 빌드 중 앱을 기동하지 않고 의존성과 업무 코드 레이어만 추출한다.
RUN java -Djarmode=tools -jar app.jar extract --layers --destination extracted

FROM eclipse-temurin:25-jre AS runtime
WORKDIR /app
LABEL com.landy.service="backend"
RUN mkdir -p /app/gc /app/logs && chown -R 10001:10001 /app
# 자주 바뀌지 않는 라이브러리부터 복사해 다음 빌드에서 해당 레이어를 재사용한다.
COPY --from=builder /build/extracted/dependencies/ ./
COPY --from=builder /build/extracted/spring-boot-loader/ ./
COPY --from=builder /build/extracted/snapshot-dependencies/ ./
COPY --from=builder /build/extracted/application/ ./
COPY deploy/elasticbeanstalk/docker-entrypoint.sh docker-entrypoint.sh
RUN chmod 0644 app.jar && chmod 0755 docker-entrypoint.sh
USER 10001:10001
EXPOSE 8080
STOPSIGNAL SIGTERM
ENTRYPOINT ["/app/docker-entrypoint.sh"]
