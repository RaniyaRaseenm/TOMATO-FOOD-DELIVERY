# ==============================================================================
# Stage 1: Build the Spring Boot JAR using Maven and Java 21
# ==============================================================================
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app

# Copy pom.xml first so Docker caches downloaded dependencies across builds
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Copy source code and build the executable JAR (tests are run in CI / locally)
COPY src ./src
RUN mvn -B clean package -DskipTests

# ==============================================================================
# Stage 2: Minimal runtime image using Eclipse Temurin JRE 21
# ==============================================================================
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Create a non-root user for better container security
RUN addgroup -S tomato && adduser -S tomato -G tomato
USER tomato

COPY --from=build /app/target/*.jar app.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]

