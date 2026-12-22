FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN mvn -B verify
FROM eclipse-temurin:21-jre
COPY --from=build /build/target/eventrelay-*.jar /app.jar
USER 10001
ENTRYPOINT ["java","-XX:MaxRAMPercentage=60","-jar","/app.jar"]
