FROM maven:3.9.6-eclipse-temurin-21 AS build
COPY pom.xml /app/pom.xml
COPY src /app/src
WORKDIR /app
RUN mvn clean package -DskipTests

FROM eclipse-temurin:21-jre
RUN apt-get update \
    && apt-get upgrade -y \
    && apt-get install -y --no-install-recommends wget \
    && rm -f /usr/bin/pebble \
    && rm -rf /var/lib/pebble /var/lib/apt/lists/*
RUN groupadd --system --gid 10001 spring && useradd --system --uid 10001 --gid 10001 spring
COPY --chown=10001:10001 --from=build /app/target/*.jar app.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app.jar"]
