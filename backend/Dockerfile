FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN adduser -S app
USER app
COPY --from=build /src/target/nexcloud.jar /app/nexcloud.jar
ENTRYPOINT ["java", "-jar", "/app/nexcloud.jar"]
