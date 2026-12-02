FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /app
COPY FlakyApp.java .
RUN javac FlakyApp.java

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S demo && adduser -S demo -G demo
USER demo
COPY --from=builder /app/FlakyApp.class .
EXPOSE 8082
ENTRYPOINT ["java", "-Xms32m", "-Xmx64m", "FlakyApp"]
