FROM docker.io/library/eclipse-temurin:25-jre-noble@sha256:24dd15ea22d69a0e802f9ed1dea120a2778de842c327586c9395e47d57a8f788

RUN apt-get update \
    && apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /srv
COPY build/libs/overload-server-0.0.1-SNAPSHOT.jar ./overload-server.jar
COPY build/distributions/overload-server-runtime-notices-0.0.1-SNAPSHOT.zip ./runtime-notices.zip
COPY data/catalog/ ./data/catalog/

USER 10891:10891
ENTRYPOINT ["java", "-jar", "/srv/overload-server.jar"]
