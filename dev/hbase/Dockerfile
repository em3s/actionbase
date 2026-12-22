FROM eclipse-temurin:21-jre-jammy

ARG HBASE_VERSION=2.5.16
RUN mkdir /opt/hbase && \
    curl -fsSL --retry 3 "https://www.apache.org/dyn/closer.lua/hbase/${HBASE_VERSION}/hbase-${HBASE_VERSION}-bin.tar.gz?action=download" | \
    tar -xz -C /opt/hbase --strip-components=1 --exclude='*/docs' --exclude='*-tests.jar'

COPY hbase-site.xml /opt/hbase/conf/

ENV HBASE_OPTS="-XX:+IgnoreUnrecognizedVMOptions -XX:UseSVE=0"
EXPOSE 2181 16000 16010 16020 16030
VOLUME /data
CMD ["/opt/hbase/bin/hbase", "master", "start"]
