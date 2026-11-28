# --- Build stage: compile + package the Spring Boot fat jar ---
# maven:3.9-eclipse-temurin-21 — matches the team Dockerfile template (M4): Temurin JDK 21
# gives us the exact Java 21 toolchain the services target, and the Maven image avoids a
# local Maven dependency during CI image builds.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src ./src
RUN mvn -q clean package -DskipTests

# --- Runtime stage: small JRE-only Alpine image (no build tooling shipped) ---
# eclipse-temurin:21-jre-alpine keeps the final image minimal (JRE, not JDK) and Alpine-small.
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "app.jar"]
