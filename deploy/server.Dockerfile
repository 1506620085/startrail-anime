FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY server/pom.xml .
COPY server/src/main/java src/main/java
COPY server/src/main/resources/db src/main/resources/db
COPY deploy/container/application.yml src/main/resources/
RUN mvn -B -DskipTests package && cp target/startrail-*.jar /app.jar

FROM eclipse-temurin:21-jre-noble
WORKDIR /app
ENV TZ=Asia/Shanghai
RUN mkdir /archive && chown 10001:10001 /archive
COPY --from=build /app.jar /app/app.jar
COPY deploy/server-health.sh /app/health.sh
USER 10001:10001
ENTRYPOINT ["java","-jar","/app/app.jar"]
