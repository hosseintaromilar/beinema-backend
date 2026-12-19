# Beinema backend (Spring Boot, Java 17) for Liara.
# Secrets come from the app's environment variables in the Liara console
# (SPRING_DATASOURCE_URL, SPRING_DATASOURCE_PASSWORD, JWT_SECRET, METIS_API_KEY, ...).
# Small Alpine images and the project's own Maven wrapper: the full maven image
# never finished downloading on Liara's builder.

FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn ./.mvn
RUN sh mvnw -B --no-transfer-progress dependency:go-offline
COPY src ./src
RUN sh mvnw -B --no-transfer-progress -DskipTests package && cp target/*.jar /src/app.jar

FROM eclipse-temurin:17-jre-alpine
WORKDIR /app
COPY --from=build /src/app.jar /app/app.jar
COPY docker-entrypoint.sh /app/docker-entrypoint.sh
RUN chmod 755 /app/docker-entrypoint.sh
ARG BUILD_VERSION=dev
ARG BUILD_COMMIT=local
ARG BUILD_DATE=unknown
ENV BEINEMA_BUILD_VERSION=$BUILD_VERSION \
    BEINEMA_BUILD_COMMIT=$BUILD_COMMIT \
    BEINEMA_BUILD_DATE=$BUILD_DATE
# uploaded files live on a Liara disk mounted here (see liara.json)
ENV BEINEMA_UPLOAD_DIR=/app/uploads \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=Asia/Tehran -Djava.awt.headless=true"
EXPOSE 8080
ENTRYPOINT ["/app/docker-entrypoint.sh"]
