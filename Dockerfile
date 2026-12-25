FROM maven:3.9.6-eclipse-temurin-21 AS build
COPY pom.xml /app/pom.xml
COPY src /app/src
WORKDIR /app
ARG MAVEN_PROFILE
RUN if [ -n "$MAVEN_PROFILE" ]; then mvn -B -ntp -P"$MAVEN_PROFILE" clean package -DskipTests; else mvn -B -ntp clean package -DskipTests; fi

FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 spring && useradd --system --uid 10001 --gid 10001 spring
COPY --chown=10001:10001 --from=build /app/target/*.jar app.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-Djava.io.tmpdir=/tmp -Dserver.tomcat.basedir=/tmp/tomcat"
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
