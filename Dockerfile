FROM eclipse-temurin:17-jre
ARG MODULE
ADD ${MODULE}/build/distributions/${MODULE}.tar /opt/
WORKDIR /opt/${MODULE}
USER 10001
ENTRYPOINT ["java", "-cp", "lib/*"]
