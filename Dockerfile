FROM node:22-alpine AS page
WORKDIR /web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS app
WORKDIR /app
COPY pom.xml ./
COPY src/main src/main
COPY --from=page /web/dist src/main/resources/static
RUN mvn -B -q package -Dmaven.test.skip=true

FROM eclipse-temurin:21-jre-alpine
RUN adduser -D -H paytrace
USER paytrace
COPY --from=app /app/target/paytrace-*.jar /paytrace.jar
ENV BIND_ADDRESS=0.0.0.0
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "/paytrace.jar"]
