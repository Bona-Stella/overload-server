FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89

WORKDIR /app
RUN apk upgrade --no-cache \
    && addgroup -S overload && adduser -S -G overload overload \
    && mkdir -p /var/log/overload && chown overload:overload /var/log/overload
COPY build/libs/overload-server-0.0.1-SNAPSHOT.jar /app/overload-server.jar

ENV OVERLOAD_PRIVATE_BIND_ADDRESS=0.0.0.0
EXPOSE 8080
USER overload
ENTRYPOINT ["java", "-jar", "/app/overload-server.jar", "--spring.profiles.active=production"]
