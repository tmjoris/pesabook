# Built inside the image so the result does not depend on whatever happens to be
# in build/libs on the machine running docker build.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace

COPY gradlew gradlew.bat ./
COPY gradle gradle
COPY build.gradle settings.gradle ./

# Dependencies resolve on their own layer so editing source does not invalidate
# it.
RUN chmod +x gradlew && ./gradlew dependencies --no-daemon || true

COPY src src
# Tests are skipped here because they need PostgreSQL and Redis containers. CI
# runs them before this image is ever built.
RUN ./gradlew bootJar --no-daemon -x test

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

RUN groupadd --system pesabook && useradd --system --gid pesabook pesabook

# The free host has 0.15 of a CPU, where the plain fat jar took over four
# minutes to start. Three things bring that to about 75 seconds:
#  - the jar is unpacked, so classes load from plain files,
#  - a class data sharing archive is recorded here by starting the context once
#    without a database, so the JVM maps those classes instead of parsing them,
#  - the JIT stops at its fast first tier (-XX:TieredStopAtLevel=1).
COPY --from=build /workspace/build/libs/*.jar /tmp/app.jar
RUN java -Djarmode=tools -jar /tmp/app.jar extract --destination /app/dist \
    && rm /tmp/app.jar \
    && cd /app/dist \
    && java -XX:ArchiveClassesAtExit=app.jsa -Dspring.context.exit=onRefresh \
        -Dspring.flyway.enabled=false -Dspring.jpa.hibernate.ddl-auto=none \
        -Dspring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access=false \
        -Dspring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect \
        -Dspring.datasource.url=jdbc:postgresql://localhost:1/training \
        -Xlog:cds=off -Xlog:cds+dynamic=off -jar app.jar > /dev/null \
    && chown -R pesabook:pesabook /app/dist

WORKDIR /app/dist
USER pesabook
EXPOSE 8080

ENTRYPOINT ["java", "-XX:SharedArchiveFile=app.jsa", "-XX:TieredStopAtLevel=1", "-Xss512k", "-jar", "app.jar"]
