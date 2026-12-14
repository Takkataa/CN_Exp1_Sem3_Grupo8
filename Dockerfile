# ============================================================
# Imagen Docker del microservicio de tickets 
# Etapa 1 compila el proyecto con Maven; etapa 2 solo trae el .jar
# para que la imagen final sea liviana (sin Maven ni código fuente).
# ============================================================

# ---------- Etapa 1: compilación ----------
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app

# Se copia primero solo el pom.xml para descargar dependencias.
# Docker cachea esta capa: si el pom no cambia, no se vuelven a descargar.
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# Se copia el código y se genera el .jar (las pruebas ya corrieron en el job "test" del pipeline)
COPY src ./src
RUN mvn -B -q package -DskipTests

# ---------- Etapa 2: ejecución ----------
FROM eclipse-temurin:21-jre
WORKDIR /app

# Carpeta donde se generan los PDF antes de subirlos a S3 (volumen de Docker en la EC2)
RUN mkdir -p /app/efs

# Se trae solo el .jar compilado desde la etapa anterior
COPY --from=build /app/target/*.jar app.jar

# Puerto en el que escucha Spring Boot
EXPOSE 8080

# Comando que arranca la aplicación
ENTRYPOINT ["java", "-jar", "app.jar"]
