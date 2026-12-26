# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-jammy@sha256:22f88be5b263ffcbe2e2d70eeea13478a6010736146194f0bfb7f68d91d5bbf1 AS builder

WORKDIR /workspace

RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*

# Copy Maven wrapper and all module POMs first for Docker layer caching
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY libs/payflow-common/pom.xml libs/payflow-common/pom.xml
COPY services/api-gateway/pom.xml services/api-gateway/pom.xml
COPY services/identity-kyc-service/pom.xml services/identity-kyc-service/pom.xml
COPY services/wallet-ledger-service/pom.xml services/wallet-ledger-service/pom.xml
COPY services/payment-service/pom.xml services/payment-service/pom.xml
COPY services/merchant-service/pom.xml services/merchant-service/pom.xml
COPY services/notification-webhook-service/pom.xml services/notification-webhook-service/pom.xml
RUN chmod +x mvnw && ./mvnw -B -ntp -pl services/identity-kyc-service -am dependency:go-offline

# Copy required module sources and package executable layered JAR
COPY libs/payflow-common/src/ libs/payflow-common/src/
COPY services/identity-kyc-service/src/ services/identity-kyc-service/src/
RUN ./mvnw -B -ntp -pl services/identity-kyc-service -am package -Dmaven.test.skip=true \
    && mv services/identity-kyc-service/target/identity-kyc-service-*.jar /workspace/app.jar \
    && java -Djarmode=tools -jar /workspace/app.jar extract --layers --launcher --destination /workspace/extracted

FROM eclipse-temurin:21-jre-jammy@sha256:c49679030e6d840bd2ec87f6f0fe4bef44f788db4b80128c2b09f71563aa1a7f AS runtime

LABEL org.opencontainers.image.title="payflow-identity-kyc-service" \
      org.opencontainers.image.description="PayFlow Identity, Authentication, RBAC, and KYC microservice" \
      org.opencontainers.image.source="https://github.com/sandip9938/payflow-enterprise"

RUN groupadd --system --gid 10001 payflow \
    && useradd --system --uid 10001 --gid payflow --home-dir /nonexistent --no-create-home --shell /sbin/nologin payflow

WORKDIR /app

COPY --from=builder /workspace/extracted/dependencies/ ./
COPY --from=builder /workspace/extracted/spring-boot-loader/ ./
COPY --from=builder /workspace/extracted/snapshot-dependencies/ ./
COPY --from=builder /workspace/extracted/application/ ./

USER 10001:10001

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom"

EXPOSE 8081

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT:-8081}/actuator/health/readiness" || exit 1

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
