FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
RUN --mount=type=cache,target=/root/.m2 mvn -B compile org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies -DincludeScope=runtime
RUN javac -encoding UTF-8 -cp 'target/classes:target/dependency/*' -d /tmp src/test/java/*.java && \
    export CLASSPATH='target/classes:target/dependency/*:/tmp' && \
    java MessageCryptoTest && java ResetCodesTest && java EmailTest && \
    FLUPPY_MAIL_USER=test@example.invalid java EmailTest && \
    FLUPPY_MAIL_USER=test@example.invalid FLUPPY_MAIL_PASSWORD=test java EmailTest configured

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/classes classes
COPY --from=build /build/target/dependency lib
CMD ["java","-cp","classes:lib/*","Main"]
