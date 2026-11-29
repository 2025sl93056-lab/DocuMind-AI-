# syntax=docker/dockerfile:1

# ---- Build stage ----
# Full JDK + Maven: runs protoc (protobuf-maven-plugin) and packages the jar.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B -DskipTests dependency:go-offline || true
COPY src ./src
RUN mvn -q -B -DskipTests package

# ---- Runtime stage ----
# JRE-only Alpine: no JDK or Maven shipped to production, smallest footprint
# and attack surface. (Swap to eclipse-temurin:21-jre if a native lib needs glibc.)
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /app/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
