# ---------- 1) 빌드 ----------
FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle build.gradle gradle.properties ./
COPY gradle ./gradle
# Windows 에서 받은 gradlew 의 줄바꿈(CRLF)을 고치고, 의존성을 먼저 받아 캐시
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew && (./gradlew --no-daemon dependencies > /dev/null || true)
COPY src ./src
RUN ./gradlew --no-daemon bootJar -x test \
 && cp "$(ls build/libs/*.jar | grep -v -- '-plain.jar' | head -n 1)" /src/app.jar

# ---------- 2) 실행 ----------
FROM eclipse-temurin:17-jre
WORKDIR /app
ENV TZ=Asia/Seoul
COPY --from=build /src/app.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Duser.timezone=Asia/Seoul", "-jar", "/app/app.jar"]
