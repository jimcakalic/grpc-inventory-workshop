# Multi-stage build for Podman Desktop / Kubernetes
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

COPY pom.xml .
COPY proto/pom.xml proto/pom.xml
COPY grpc-transport/pom.xml grpc-transport/pom.xml
COPY common-grpc/pom.xml common-grpc/pom.xml
COPY registry/pom.xml registry/pom.xml
COPY inventory-server/pom.xml inventory-server/pom.xml
COPY inventory-client/pom.xml inventory-client/pom.xml

COPY proto/src proto/src
COPY grpc-transport/src grpc-transport/src
COPY common-grpc/src common-grpc/src
COPY registry/src registry/src
COPY inventory-server/src inventory-server/src
COPY inventory-client/src inventory-client/src

RUN apk add --no-cache maven && mvn clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

ARG MODULE_NAME=inventory-server
COPY --from=builder /workspace/${MODULE_NAME}/target/*.jar /app/service.jar

EXPOSE 8080 8081 8082 8083 8084 8085 8086 9090 9091 19091 19092 19093
ENTRYPOINT ["java", "-jar", "/app/service.jar"]
