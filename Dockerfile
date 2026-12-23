# ---------- build stage ----------
FROM eclipse-temurin:21-jdk AS builder
WORKDIR /app

COPY gradlew .
COPY gradle gradle
COPY build.gradle settings.gradle ./
RUN chmod +x gradlew

# 의존성만 먼저 받아 별도 레이어로 둔다. build.gradle이 그대로면 이 레이어가 캐시에서 재사용돼
# 소스만 바뀐 빌드는 Maven Central에 다시 접속하지 않는다 (요청 제한 429로 빌드가 깨지는 것을 줄인다).
# 임시 클래스 하나로 bootJar를 돌려야 컴파일·어노테이션 프로세서·런타임 jar가 모두 내려받아진다.
RUN mkdir -p src/main/java \
    && echo 'public class DependencyWarmup { public static void main(String[] args) {} }' > src/main/java/DependencyWarmup.java \
    && ./gradlew --no-daemon bootJar -x test \
    && rm -rf src build

COPY src src
# --offline: 위 레이어에 받아 둔 의존성만 쓴다. 빠진 것이 있으면 여기서 바로 실패해 드러난다.
RUN ./gradlew --no-daemon --offline bootJar -x test

# ---------- run stage ----------
FROM eclipse-temurin:21-jre
WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

ENV TZ=Asia/Seoul
RUN ln -snf /usr/share/zoneinfo/$TZ /etc/localtime && echo $TZ > /etc/timezone

COPY --from=builder /app/build/libs/*.jar app.jar

# 앱을 root가 아닌 전용 계정으로 실행한다. 앱이 뚫려도 컨테이너 안에서 할 수 있는 일이
# 이 계정 권한으로 제한된다. 8080은 root가 필요 없는 포트이고, 앱이 쓰는 임시 파일
# (업로드·엑셀)은 누구나 쓸 수 있는 /tmp에 만들어진다.
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin app
USER app

# 이 이미지가 어느 커밋으로 빌드됐는지 /actuator/info로 드러낸다 — 배포 smoke check가
# "새 버전이 실제로 떴는지"를 이 값으로 확인한다. 커밋마다 값이 달라 그 아래 레이어가
# 매번 새로 만들어지므로, 캐시를 살리려고 맨 끝에 둔다.
ARG BUILD_SHA=unknown
ENV BUILD_SHA=${BUILD_SHA}

EXPOSE 8080

# 컨테이너 자체 헬스체크 — Coolify가 기동 실패를 감지할 수 있게 함
HEALTHCHECK --interval=30s --timeout=5s --start-period=90s --retries=3 \
  CMD curl -fsS http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["java", "-Duser.timezone=Asia/Seoul", "-jar", "/app/app.jar"]