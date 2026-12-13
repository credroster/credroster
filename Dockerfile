# Builds the web app and the server into one image. Build from the repository root: docker build -t credroster .

# Base images are pinned by digest (Dependabot keeps them current), so a retagged image cannot change the build.
#
# The image is built for linux/amd64 and linux/arm64. The web app and the jar are the same on every platform, so stages
# 1 and 2 run once on the build machine's own platform ($BUILDPLATFORM); only stage 3 is per platform.
# 1. Web app (Vite, pnpm). Gradle ships web/dist inside the jar.
FROM --platform=$BUILDPLATFORM node:26-slim@sha256:0266f6c9d930c7e62881a56f737231ea23fc02b0e96703da0784a09032f71389 AS web
RUN npm install -g pnpm@12.21.0   # the version in web/package.json's packageManager
WORKDIR /build/web
COPY web/package.json web/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY web/ ./
RUN pnpm build

# 2. Server jar, with the built web app copied in so Gradle does not need Node.
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk@sha256:eb239215d8ac266fa3bee3a79b24274dcfb53ce7e762d24d2147685435b1aaec AS server
# The version the app shows: the release workflow passes the tag (without "v") or main-<commit>.
ARG CREDROSTER_VERSION=dev
WORKDIR /build/server
COPY server/gradlew ./
COPY server/gradle ./gradle
COPY server/settings.gradle server/build.gradle server/gradle.properties ./
RUN ./gradlew --no-daemon -PskipFrontend dependencies > /dev/null
COPY server/ ./
COPY --from=web /build/web/dist ../web/dist
RUN ./gradlew --no-daemon -PskipFrontend -PcredrosterVersion="$CREDROSTER_VERSION" shadowJar -x test \
 && cp build/libs/*-all.jar /credroster.jar

# 3. Runtime, one per target platform. The JRE image's digest is a multi-platform index.
FROM eclipse-temurin:25-jre@sha256:9d77fb5aea608a432ba5d27f56955e785b8f7f2f646672f702d1c662d4de556c
RUN useradd --system --uid 10001 credroster
COPY --from=server /credroster.jar /app/credroster.jar
USER credroster
EXPOSE 9091
# Healthy once /health says UP, so `docker compose up --wait` and depends_on wait for a working server. The image has no
# curl or wget, so bash's /dev/tcp makes the request. Kubernetes ignores this and uses its own probes.
HEALTHCHECK --interval=15s --timeout=3s --start-period=90s --start-interval=2s --retries=3 \
  CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/${MICRONAUT_SERVER_PORT:-9091} && printf 'GET /health HTTP/1.0\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]
ENTRYPOINT ["java", "-jar", "/app/credroster.jar"]
