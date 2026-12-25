FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
# Tests need Docker, so they run in CI, not here.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp package -DskipTests

FROM eclipse-temurin:25-jre-alpine
# The base image can be older than the fixes of its packages.
# 1000 is also who must own the directory with the list of removals (docs/runbooks/production.md).
RUN apk upgrade --no-cache && adduser -D -u 1000 utp && install -d -o utp -g utp /removals
USER utp
COPY --from=build /app/target/utp-backend-*.jar /app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
