FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY HealthyApp.java .
RUN javac HealthyApp.java

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S demo && adduser -S demo -G demo
USER demo
COPY --from=builder /app/HealthyApp.class .
EXPOSE 8081
ENTRYPOINT ["java", "-Xms32m", "-Xmx64m", "HealthyApp"]
