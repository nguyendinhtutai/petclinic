# syntax=docker/dockerfile:1
FROM maven:3.9.11-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN --mount=type=cache,id=petclinic-maven,target=/root/.m2/repository,sharing=locked \
    mvn -B -ntp -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/app.jar app.jar
USER 10001:10001
EXPOSE 8081
ENTRYPOINT ["java","-jar","app.jar"]
