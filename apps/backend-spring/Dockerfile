FROM eclipse-temurin:25-jdk-noble AS build
WORKDIR /build

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/main/ src/main/
RUN sed -i 's/\r$//' mvnw && sh mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:25-jre-noble
WORKDIR /app
COPY --from=build /build/target/backend-spring-*.jar app.jar
ENTRYPOINT ["java", "-Duser.timezone=UTC", "-jar", "/app/app.jar"]
