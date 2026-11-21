# One Dockerfile for all four services.
# docker-compose passes MODULE=order-service (etc.) as a build argument.
#
# Stage 1 builds the jar with Maven, stage 2 copies only the jar into a small JRE image.
# That keeps Maven, the source code and the ~/.m2 cache out of the final image.

# ---------- build ----------
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /build
COPY . .
# The cache mount keeps downloaded dependencies between builds, so the
# second "docker compose build" is much faster than the first.
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -q -DskipTests -pl ${MODULE} -am package \
 && cp ${MODULE}/target/${MODULE}-*.jar /build/app.jar

# ---------- run ----------
FROM eclipse-temurin:21-jre
WORKDIR /app
# don't run as root inside the container
RUN useradd --system --uid 1001 appuser
USER appuser
COPY --from=build /build/app.jar app.jar
# MaxRAMPercentage: let the JVM size its heap from the container's memory limit
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
