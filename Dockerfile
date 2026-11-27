FROM eclipse-temurin:17-jdk-alpine
WORKDIR /app
COPY . .
RUN mkdir -p out lib && \
    wget -O lib/mysql-connector-j.jar https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar && \
    javac -encoding UTF-8 -d out BloodBankServer.java Database.java
CMD ["java", "-cp", "out:lib/*", "BloodBankServer"]
