FROM --platform=$BUILDPLATFORM node:24-alpine AS guides
WORKDIR /guides
COPY guides/package.json guides/package-lock.json ./
RUN npm ci
COPY guides .
RUN npm run build

FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk AS server
ARG STORAGE=
WORKDIR /src
COPY . .
RUN ./gradlew :server:bootJar --no-daemon ${STORAGE:+-Pstorage=$STORAGE}
RUN mv server/build/libs/server-*.jar /server.jar

FROM eclipse-temurin:25-jre
ARG STORAGE=
ENV SERVER_PORT=9300 \
    SPRING_WEB_RESOURCES_STATIC_LOCATIONS=file:/app/guides/ \
    ACTIONBASE_STORAGE_TYPE=${STORAGE:-memory} \
    ACTIONBASE_STORAGE_OPTIONS_URL=file:///data
COPY --from=server /server.jar /app/server.jar
COPY --from=guides /guides/dist /app/guides
RUN useradd --system actionbase && install -d -o actionbase /data
USER actionbase
VOLUME /data
EXPOSE 9300
ENTRYPOINT ["java", "--enable-native-access=ALL-UNNAMED", "-jar", "/app/server.jar"]
