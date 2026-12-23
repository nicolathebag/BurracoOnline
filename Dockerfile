FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# Copy Gradle wrapper and version catalog only (exclude gradle-daemon-jvm.properties requiring JDK 25)
COPY gradle/wrapper ./gradle/wrapper
COPY gradle/libs.versions.toml ./gradle/libs.versions.toml
COPY gradlew gradle.properties build.gradle.kts settings.gradle.kts ./

COPY shared ./shared
COPY server ./server

RUN sed -i 's/\r$//' gradlew && chmod +x gradlew \
    && ./gradlew :server:installDist --no-daemon -Dorg.gradle.jvmargs="-Xmx1024m -Dfile.encoding=UTF-8"

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/server/build/install/server ./
ENV PORT=8080
ENV JAVA_OPTS="-XX:MaxRAMPercentage=75.0 -XX:+UseSerialGC"
EXPOSE 8080
CMD ["./bin/server"]
