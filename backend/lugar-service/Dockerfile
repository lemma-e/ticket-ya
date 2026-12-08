FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY security-common/pom.xml ./security-common/pom.xml
COPY security-common/src ./security-common/src
RUN mvn -q -f security-common/pom.xml -DskipTests install

COPY lugar-service/pom.xml ./lugar-service/pom.xml
COPY lugar-service/src ./lugar-service/src
RUN mvn -q -f lugar-service/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/lugar-service/target/*.jar app.jar
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
