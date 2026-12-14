-- ============================================================
-- Script de la base de datos (MySQL 8 en Amazon RDS)
-- Base: ticketsdb
--
-- Hibernate crea estas tablas solo al arrancar la app (ddl-auto=update).
-- Este script sirve para crearlas a mano o para revisar su estructura.
-- ============================================================

CREATE DATABASE IF NOT EXISTS ticketsdb;
USE ticketsdb;

-- Tabla de las sumativas anteriores: un registro por ticket generado
CREATE TABLE IF NOT EXISTS tickets (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    evento_id       VARCHAR(255) NOT NULL,
    usuario_id      VARCHAR(255) NOT NULL,
    nombre_archivo  VARCHAR(255),
    ruta_efs        VARCHAR(255),
    ruta_s3         VARCHAR(255),
    precio          DOUBLE,
    estado          VARCHAR(255),          -- RESERVADO | VENDIDO | CANCELADO
    fecha_creacion  DATETIME(6),
    PRIMARY KEY (id)
);

-- Tabla nueva de la Semana 8: mensajes consumidos de la cola 1 (tickets.cola)
-- por el endpoint POST /api/tickets/cola/procesar
CREATE TABLE IF NOT EXISTS ticket_procesado (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    ticket_id        BIGINT       NOT NULL,
    operacion        VARCHAR(255) NOT NULL, -- GENERADO | MODIFICADO | SUBIDO_S3 | ELIMINADO
    evento_id        VARCHAR(255),
    usuario_id       VARCHAR(255),
    precio           DOUBLE,
    estado           VARCHAR(255),
    ruta_s3          VARCHAR(255),
    fecha_mensaje    VARCHAR(255),          -- cuándo se publicó en la cola
    fecha_procesado  DATETIME(6),           -- cuándo se guardó en la base
    PRIMARY KEY (id)
);
