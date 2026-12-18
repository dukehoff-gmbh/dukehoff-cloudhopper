# The image of the push gateway, built by the release workflow from the executable jar of the build
# (mvn install creates target/push-gateway-<version>-exec.jar). The TCK builds the same image with Jib.
FROM gcr.io/distroless/java21-debian12
COPY target/push-gateway-*-exec.jar /app/push-gateway.jar
ENTRYPOINT ["java", "-jar", "/app/push-gateway.jar"]
