# ---- build ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
COPY config ./config
RUN mvn -q -B package -DskipTests

# ---- run ----
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/target/fix-order-gateway.jar app.jar
COPY --from=build /app/config ./config
EXPOSE 9878 7070
ENTRYPOINT ["java", "-jar", "app.jar"]
