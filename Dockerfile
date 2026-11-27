FROM eclipse-temurin:17-jdk-alpine
WORKDIR /app
COPY . .
RUN mkdir -p out && javac -encoding UTF-8 -d out BloodBankServer.java Database.java
CMD ["java", "-cp", "out:lib/*", "BloodBankServer"]
