# Multi-stage build for Podman Desktop / Kubernetes
FROM maven:3.9.16-eclipse-temurin-21-noble AS builder
WORKDIR /workspace

COPY pom.xml .
COPY proto/pom.xml proto/pom.xml
COPY grpc-transport/pom.xml grpc-transport/pom.xml
COPY common-grpc/pom.xml common-grpc/pom.xml
COPY registry/pom.xml registry/pom.xml
COPY inventory-server/pom.xml inventory-server/pom.xml
COPY inventory-client/pom.xml inventory-client/pom.xml
COPY config/pmd-ruleset.xml config/pmd-ruleset.xml

COPY proto/src proto/src
COPY grpc-transport/src grpc-transport/src
COPY common-grpc/src common-grpc/src
COPY registry/src registry/src
COPY inventory-server/src inventory-server/src
COPY inventory-client/src inventory-client/src

RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S workshop && adduser -S workshop -G workshop && mkdir -p /data && chown workshop:workshop /data

ARG MODULE_NAME=inventory-server
COPY --from=builder --chown=workshop:workshop /workspace/${MODULE_NAME}/target/*.jar /app/service.jar

USER workshop
EXPOSE 8080 8081 8085 9090 9091
ENTRYPOINT ["java", "-jar", "/app/service.jar"]
