# Image du backend en deux etapes: compilation avec Maven, puis execution sur un JRE seul.
#   docker compose --profile app up -d --build

# --- 1. Compilation ---
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
# Les tests tournent dans la CI (ils ont besoin de PostgreSQL): ici on ne fait que construire le jar
RUN mvn -B -q package -DskipTests

# --- 2. Execution ---
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
# Utilisateur sans privileges: l'application ne tourne pas en root dans le conteneur
RUN addgroup -S app && adduser -S app -G app
COPY --from=build /build/target/*.jar app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
