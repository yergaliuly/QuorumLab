# Build context: quorum-node/build/install/quorum-node (after Gradle installDist).
FROM eclipse-temurin:21-jre-noble@sha256:5112224de7021c323cbd1ba750c49c4366525aaa91d0b24ce8fe8708f78e4600
COPY . /opt/quorumlab/
RUN mkdir -p /var/lib/quorumlab && chown 10001:10001 /var/lib/quorumlab && chmod +x /opt/quorumlab/bin/quorum-node
USER 10001:10001
VOLUME ["/var/lib/quorumlab"]
ENV JAVA_OPTS="-Xms64m -Xmx256m"
EXPOSE 7101 8101
ENTRYPOINT ["/opt/quorumlab/bin/quorum-node"]
CMD ["/opt/quorumlab/node.properties"]
