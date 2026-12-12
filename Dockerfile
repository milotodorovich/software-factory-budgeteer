# Budgeteer production image. Built with `podman build -t budgeteer .` (bin/prod).
# Plain Dockerfile syntax only, so `docker build` works too.
#
#   1. web:   Node builds web/ into api/resources/public (Vite outDir)
#   2. build: Clojure CLI + tools.build makes api/target/budgeteer.jar
#   3. runtime: slim JRE 21 runs the jar on 0.0.0.0:3000 inside the container

# --- 1. web build -------------------------------------------------------------
FROM docker.io/library/node:22-bookworm-slim AS web
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci
COPY web/ ./
# vite.config.ts writes to ../api/resources/public
RUN mkdir -p /src/api/resources && npm run build

# --- 2. uberjar ---------------------------------------------------------------
FROM docker.io/library/clojure:temurin-21-tools-deps-bookworm-slim AS build
WORKDIR /src/api
# Prefetch dependencies first so code changes reuse this layer.
COPY api/deps.edn ./
RUN clojure -P && clojure -P -T:build
COPY api/ ./
COPY --from=web /src/api/resources/public ./resources/public
RUN clojure -T:build uber

# --- 3. runtime ---------------------------------------------------------------
FROM docker.io/library/eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /src/api/target/budgeteer.jar ./budgeteer.jar
# BIND_HOST=0.0.0.0 is only ever set here: inside a container 127.0.0.1 is not
# reachable from the host. compose.yaml publishes the port on the host's
# 127.0.0.1 only.
ENV PORT=3000 \
    BIND_HOST=0.0.0.0 \
    BUDGETEER_DB=/data/budgeteer.db
RUN mkdir -p /data
VOLUME /data
EXPOSE 3000
CMD ["java", "--enable-native-access=ALL-UNNAMED", "-Djava.net.preferIPv4Stack=true", "-jar", "budgeteer.jar"]
