# syntax=docker/dockerfile:1

# ---- Build stage ----
# Full JDK + Maven: needed to run protoc (via protobuf-maven-plugin) and package the jar.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B -DskipTests dependency:go-offline || true
COPY src ./src
RUN mvn -q -B -DskipTests package

# ---- Runtime stage ----
# JRE-only Alpine: smallest footprint and attack surface; we ship neither the JDK
# nor Maven to production. (Fall back to eclipse-temurin:21-jre if a native lib needs glibc.)
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /app/target/*.jar app.jar
USER app
EXPOSE 8081 9090
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
