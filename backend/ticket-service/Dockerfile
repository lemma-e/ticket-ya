FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY security-common/pom.xml ./security-common/pom.xml
COPY security-common/src ./security-common/src
RUN mvn -q -f security-common/pom.xml -DskipTests install

COPY http-common/pom.xml ./http-common/pom.xml
COPY http-common/src ./http-common/src
RUN mvn -q -f http-common/pom.xml -DskipTests install

COPY ticket-service/pom.xml ./ticket-service/pom.xml
COPY ticket-service/src ./ticket-service/src
RUN mvn -q -f ticket-service/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/ticket-service/target/*.jar app.jar
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
