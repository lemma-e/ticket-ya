FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY security-common/pom.xml ./security-common/pom.xml
COPY security-common/src ./security-common/src
RUN mvn -q -f security-common/pom.xml -DskipTests install

COPY api-gateway/pom.xml ./api-gateway/pom.xml
COPY api-gateway/src ./api-gateway/src
RUN mvn -q -f api-gateway/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/api-gateway/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
