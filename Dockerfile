FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src src
RUN mvn -B -q package -DskipTests

FROM eclipse-temurin:21-jre
RUN useradd --system cards
WORKDIR /app
COPY --from=build /src/target/cards.jar .
# The load test needs nothing but the plain classes
COPY --from=build /src/target/classes classes
USER cards
EXPOSE 8080 8583
ENTRYPOINT ["java", "-XX:+UseZGC", "-XX:+ZGenerational", "-Xmx512m", "-jar", "cards.jar"]
