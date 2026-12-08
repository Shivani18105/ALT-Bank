# Build from the REPOSITORY ROOT:  docker build -f backend/Dockerfile .
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY backend/pom.xml backend/pom.xml
COPY backend/src backend/src
COPY database database
COPY frontend frontend
RUN mvn -q -f backend/pom.xml -DskipTests package

FROM eclipse-temurin:17-jre
RUN groupadd --system alt && useradd --system --gid alt --home /app alt
WORKDIR /app
COPY --from=build /build/backend/target/alt-bank.jar /app/alt-bank.jar
RUN mkdir -p /app/logs && chown -R alt:alt /app
USER alt
EXPOSE 8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75"
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/alt-bank.jar"]
