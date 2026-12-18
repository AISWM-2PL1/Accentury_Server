# syntax=docker/dockerfile:1
# BE(Spring Boot) 컨테이너 이미지 (KAN-120).
# 빌드 컨텍스트는 backend/다 - 이 디렉터리가 자체 settings.gradle과 래퍼를 가진 독립
# Gradle 프로젝트이고, 루트 프로젝트(:app, Android)와는 별개다.
#   docker build -t accentury-backend:dev backend

# --- 빌드 스테이지 ---------------------------------------------------------
# 툴체인이 Java 25를 요구한다(build.gradle) - JDK도 25로 맞춰 foojay 리졸버가 런타임을
# 따로 내려받지 않게 한다.
# 빌드 머신의 아키텍처로 한 번만 돈다 (KAN-381, --platform=$BUILDPLATFORM). 이미지는 amd64와 arm64를 함께 담는데
# (scripts/push-images.sh) jar는 아키텍처와 무관하므로, Gradle을 QEMU로 arm64 흉내까지 내며 두 번 돌릴 이유가 없다.
# 고정한 digest는 두 아키텍처를 다 담은 인덱스라(2026-12-16 확인) 어느 빌드 머신에서도 같은 판이 선택된다.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk@sha256:eb239215d8ac266fa3bee3a79b24274dcfb53ce7e762d24d2147685435b1aaec AS build
WORKDIR /workspace

# 래퍼와 빌드 스크립트를 먼저 복사한다 - 소스만 바뀐 재빌드가 Gradle **배포본** 내려받기
# 레이어를 재사용한다. 의존성은 여기서 받지 않는다(--version은 배포본만 받는다) - 의존성
# 해석은 아래 bootJar에서 일어나고, 그 레이어는 COPY src 뒤라 소스가 바뀔 때마다 무효화된다.
# 그래서 의존성 캐시는 레이어가 아니라 BuildKit 캐시 마운트로 재사용한다.
COPY gradlew settings.gradle build.gradle ./
COPY gradle gradle
RUN --mount=type=cache,target=/root/.gradle \
    chmod +x gradlew && ./gradlew --no-daemon --version > /dev/null

COPY src src
# 테스트는 이미지 빌드에서 돌리지 않는다 - Testcontainers가 도커 데몬을 요구하는데(KAN-123)
# 빌드 컨테이너 안에는 없다. 테스트는 CI(test.yml)가 담당한다.
RUN --mount=type=cache,target=/root/.gradle \
    ./gradlew --no-daemon bootJar -x test \
 && rm -f build/libs/*-plain.jar \
 && mv build/libs/*.jar build/app.jar

# --- 실행 스테이지 ---------------------------------------------------------
# JRE는 Temurin 25.0.5.1+2 이상이어야 한다. CVE-2026-114938(java4shell)을 고친 첫 판이므로 digest를
# 이보다 옛 판으로 되돌리지 않는다 (KAN-365). 이 digest도 amd64와 arm64를 함께 담은 인덱스라, 이 스테이지는
# 대상 아키텍처마다 자기 판을 고른다 (KAN-381).
FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c AS runtime

# 비루트 실행 (NFR-SC-04) - 컨테이너가 뚫려도 호스트 권한으로 번지지 않게 한다.
RUN groupadd --system --gid 10001 accentury \
 && useradd --system --uid 10001 --gid accentury --home-dir /app --shell /usr/sbin/nologin accentury

WORKDIR /app
COPY --from=build /workspace/build/app.jar /app/app.jar

# RDS 전역 CA 번들 (KAN-245). JDBC URL의 sslmode=verify-full이 이 파일로 RDS 서버 인증서와 호스트 이름을
# 검증한다 (SSM SPRING_DATASOURCE_URL의 sslrootcert, infra/modules/config). 체크섬을 고정해 빌드 중 받은
# 파일이 바뀌었으면 빌드가 실패한다 - AWS가 번들을 갱신하면(CA 교체 공지) 새 해시로 이 줄을 고친다.
# 로컬 compose의 PostgreSQL은 URL에 sslmode가 없어 이 파일을 쓰지 않는다.
# 디렉터리를 먼저 만든다 - ADD가 상위 디렉터리를 만들면 --chmod(644)가 디렉터리에도 걸려 실행 비트가 빠지고,
# 비루트 사용자가 파일에 닿지 못한다 (2026-10-03 로컬 빌드에서 확인).
RUN mkdir -m 755 /app/certs
ADD --checksum=sha256:90a6f1a7978a1b1b096dca6c57511ca48d3b8cf052f8e704baf358f34ea2f21b --chmod=644 \
    https://truststore.pki.rds.amazonaws.com/global/global-bundle.pem /app/certs/rds-global-bundle.pem
USER accentury

EXPOSE 8080

# JVM은 기본적으로 컨테이너 메모리 한도의 25%만 힙으로 쓴다 - 512MB 컨테이너면 힙이
# 128MB라 기동조차 빠듯하다. 한도의 60%를 쓰게 올리고, 힙이 마르면 살아 있는 척하지 말고
# 즉시 죽어 오케스트레이터가 다시 띄우게 한다(ExitOnOutOfMemoryError).
# 60%는 Fargate 태스크 1GB 기준이다 (KAN-381, 그 전 2GB에서는 75%). 힙 상한이 약 614MB이고, 남는 약 400MB에 힙 밖
# 메모리(클래스 정보, JIT 코드, 스레드 스택, AWS 클라이언트 버퍼 - 200MB에서 300MB)가 든다. 75%(768MB)면 힙이 찰 때
# 합이 1GB를 넘어 컨테이너가 Java 오류 로그 없이 강제 종료(OOM kill)될 수 있다. 2GB로 물러서도 60%면 힙 1.2GB라 충분하다.
# JIT 컴파일러는 C1까지만 쓴다(TieredStopAtLevel=1, KAN-381). 기본값은 자주 도는 코드를 C2로 한 번 더 깊게 최적화하는데,
# 버스트가 없는 Fargate 0.25 vCPU에서는 그 컴파일이 기동 중의 적은 CPU를 Spring 초기화와 나눠 써 기동이 크게 늘어나는 것으로 본다.
# 2026-12-16 맥 arm64 실측(CPU 0.25, 메모리 1GB 한도)에서 Spring 기동은 기본 75.2초, C1만 29.4초였다(CPU 0.5 기본은 27.2초).
# 대가는 최고 처리 성능이 C2보다 낮은 것인데, prod 평소 CPU는 분당 p99 6.7%(0.5 vCPU 기준)라 여유가 크다.
# 오래 도는 CPU 작업이 생기거나 태스크를 0.5 vCPU 이상으로 키우면 이 옵션을 다시 본다.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=60.0 -XX:InitialRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError -XX:TieredStopAtLevel=1"

# exec로 넘겨 java가 PID 1이 되게 한다 - 그래야 docker stop의 SIGTERM이 셸에 먹히지 않고
# 스프링의 우아한 종료까지 도달한다.
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
