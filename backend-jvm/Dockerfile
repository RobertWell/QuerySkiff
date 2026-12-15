# QuerySkiff backend-jvm (HEL-95) — multi-stage: React build → Maven/Quarkus
# build → JRE runtime. Mirrors the Python image's shape: same frontend bundle,
# same env contract (QUERYSKIFF_*/MINIO_*), same port. Build context = repo root:
#   docker build -f backend-jvm/Dockerfile -t queryskiff-backend-jvm .
FROM node:24-slim AS frontend
WORKDIR /fe
COPY frontend/package.json frontend/package-lock.json* ./
RUN npm install --no-audit --no-fund
COPY frontend/ ./
RUN npx vite build --outDir /fe-dist --emptyOutDir

# The Maven repository backend-tests already filled (GitLab cache queryskiff-m2). HEL-841: without it
# `dependency:go-offline` took 982 s and build-image hit its 40-min timeout, so cve-scan-artifact never ran.
# CI passes it in with `--build-context m2=.m2/repository`, which replaces this empty stage; a plain local
# build gets nothing and downloads as before.
FROM scratch AS m2

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /w
COPY backend-jvm/pom.xml ./
COPY --from=m2 / /root/.m2/repository/
# warm the dependency cache before sources so code edits don't re-download
RUN mvn -q -B dependency:go-offline || true
COPY backend-jvm/src ./src
# the SPA route serves this exact resource path (SpaResource); Quarkus static
# handling serves the assets — matching the Python STATIC_DIR mount
COPY --from=frontend /fe-dist ./src/main/resources/META-INF/resources/queryskiff
RUN mvn -q -B -DskipTests package

# HEL-1020: DuckDB's httpfs extension, over https and only with the sha256 pinned in pom.xml beside the DuckDB
# version (was: plain http, unchecked, so anyone on the path could swap native code that runs in this process).
FROM maven:3.9-eclipse-temurin-21 AS httpfs
COPY backend-jvm/pom.xml backend-jvm/fetch-httpfs.sh /x/
RUN sh /x/fetch-httpfs.sh /x/pom.xml /ext

FROM eclipse-temurin:21-jre
# Ship the base's security fixes, not the base as tagged: the runtime scan found openssl
# CVE-2026-84782 (HIGH, fixed in 3.5.5-1ubuntu3.6) on eclipse-temurin:21-jre before the tag
# caught up (job 15154, 2026-09-30). Same bounded-retry shape as the rest of the fleet
# (HEL-528): the apt mirror mid-sync 404s/size-mismatches, so one attempt is not a verdict.
RUN set -eu; ok=0; \
    for attempt in 1 2 3; do \
      if apt-get update && apt-get -y --fix-missing upgrade; then ok=1; break; fi; \
      echo "apt attempt ${attempt} failed (mirror index mid-sync?) - retrying in 20s"; \
      sleep 20; \
    done; \
    test "$ok" = 1; \
    rm -rf /var/lib/apt/lists/*
# The base image ships Canonical's `pebble` service manager as a standalone Go binary (/usr/bin/pebble, no
# package owns it, so `apt-get upgrade` never updates it). Built with go1.27.1, it carries fixable Go
# stdlib HIGHs (CVE-2026-78667, fix 1.26.9 / 1.27.2) that blocked cve-scan-artifact from 2026-10-12 on.
# Nothing here runs it — the container's command is `java -jar` — so it is removed, not waited on.
RUN rm -f /usr/bin/pebble
WORKDIR /app
COPY --from=build /w/target/quarkus-app/ ./
# DuckDB's httpfs extension is fetched at first INSTALL; place it in the extension cache at BUILD time so the
# runtime never needs network access to extensions.duckdb.org. Checked against pom.xml in the httpfs stage above.
COPY --from=httpfs /ext/ /root/.duckdb/extensions/
EXPOSE 5400
ENV QUARKUS_HTTP_PORT=5400 QUARKUS_HTTP_HOST=0.0.0.0
CMD ["java", "-jar", "quarkus-run.jar"]
