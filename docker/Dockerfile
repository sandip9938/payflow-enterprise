# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-jammy@sha256:22f88be5b263ffcbe2e2d70eeea13478a6010736146194f0bfb7f68d91d5bbf1 AS builder

WORKDIR /workspace

# Install unzip so mvnw fetches the .zip matching the pinned distributionSha256Sum
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

# Copy Maven wrapper and POM first to maximize Docker layer caching
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline

# Copy application source and package executable JAR (tests run in CI)
COPY src/main/ src/main/
RUN ./mvnw -B -ntp package -Dmaven.test.skip=true \
    && mv target/payflow-enterprise-*.jar /workspace/app.jar \
    && java -Djarmode=tools -jar /workspace/app.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:21-jre-jammy@sha256:c49679030e6d840bd2ec87f6f0fe4bef44f788db4b80128c2b09f71563aa1a7f AS runtime

LABEL org.opencontainers.image.title="payflow-enterprise" \
      org.opencontainers.image.description="Enterprise FinTech Digital Wallet, Double-Entry Ledger, and Merchant Payment Orchestration Platform" \
      org.opencontainers.image.source="https://github.com/sandip9938/payflow-enterprise"

# Create dedicated non-root system user/group
RUN groupadd --system --gid 10001 payflow \
    && useradd --system --uid 10001 --gid payflow --home-dir /nonexistent --no-create-home --shell /sbin/nologin payflow

WORKDIR /app

# Copy layered JAR artifacts as root-owned read-only files for runtime hardening
COPY --from=builder /workspace/extracted/dependencies/ ./
COPY --from=builder /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder /workspace/extracted/application/ ./

USER 10001:10001

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT:-8080}/actuator/health/readiness" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
