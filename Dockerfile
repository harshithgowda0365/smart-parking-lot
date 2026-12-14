FROM eclipse-temurin:21-jdk
WORKDIR /app
COPY SmartParkingLot.java ParkingServer.java ./
COPY web/ ./web/
RUN javac SmartParkingLot.java ParkingServer.java
CMD ["java", "ParkingServer"]