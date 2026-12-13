FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY pom.xml .
COPY contracts/ contracts/
COPY api/ api/
COPY relay/ relay/
COPY worker/ worker/
COPY checks/ checks/
RUN --mount=type=cache,target=/root/.m2,sharing=locked mvn -B -ntp package

FROM eclipse-temurin:17-jre
WORKDIR /app
ARG SERVICE
COPY --from=build /src/${SERVICE}/target/${SERVICE}-1.0.0.jar app.jar
USER 10001
ENTRYPOINT ["java", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-jar", "/app/app.jar"]
