ARG BUILD_MODE=source
FROM mcr.microsoft.com/openjdk/jdk:21-ubuntu AS source
WORKDIR /src
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src/main/ src/main/
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    sh mvnw -B -Dmaven.test.skip=true package && cp target/*.jar /app.jar

FROM scratch AS local
COPY target/*.jar /app.jar

FROM ${BUILD_MODE} AS artifact

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=artifact /app.jar ./app.jar
RUN mkdir /uploads && chown 10001:10001 /uploads
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-Xms64m -Xmx256m -XX:ActiveProcessorCount=2 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=20s --timeout=8s --start-period=90s --retries=8 \
    CMD bash -ec 'exec 3<>/dev/tcp/127.0.0.1/$SERVER_PORT; printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3; read -r proto status rest <&3; test "$status" = 200'
ENTRYPOINT ["java","-jar","/app/app.jar"]
