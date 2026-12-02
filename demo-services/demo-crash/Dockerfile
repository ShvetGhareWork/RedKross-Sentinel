FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY CrashApp.java .
RUN javac CrashApp.java

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S demo && adduser -S demo -G demo
USER demo
COPY --from=builder /app/CrashApp.class .
EXPOSE 8083
ENTRYPOINT ["java", "-Xms32m", "-Xmx64m", "CrashApp"]
