FROM eclipse-temurin:17-jre

WORKDIR /app
ARG JAR_FILE=target/pay-info-0.1.0-SNAPSHOT.jar
COPY ${JAR_FILE} /app/pay-info.jar

ENTRYPOINT ["java", "-jar", "/app/pay-info.jar"]
