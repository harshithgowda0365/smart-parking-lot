FROM maven:3.9-eclipse-temurin-21 AS dependencies
RUN mvn -B dependency:copy -Dartifact=org.postgresql:postgresql:42.7.15 -DoutputDirectory=/drivers

FROM eclipse-temurin:21-jdk
WORKDIR /app
COPY --from=dependencies /drivers/ ./drivers/
COPY *.java ./
RUN javac *.java
CMD ["java", "-cp", ".:drivers/*", "ParkingServer"]
