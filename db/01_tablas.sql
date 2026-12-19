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
    mensaje_id       VARCHAR(36)  UNIQUE,     -- Examen: idempotencia (un mensaje no se guarda dos veces)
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

-- Examen: eventos disponibles para la venta de entradas
CREATE TABLE IF NOT EXISTS eventos (
    id      BIGINT       NOT NULL AUTO_INCREMENT,
    nombre  VARCHAR(255) NOT NULL,
    fecha   DATE         NOT NULL,
    precio  DOUBLE       NOT NULL,          -- precio unitario de la entrada
    PRIMARY KEY (id)
);

-- Examen: compras procesadas por el consumidor de la cola compras.solicitudes
CREATE TABLE IF NOT EXISTS compras (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    compra_id        VARCHAR(36)  NOT NULL, -- UUID generado por el BFF
    evento_id        BIGINT       NOT NULL,
    nombre_evento    VARCHAR(255),
    fecha_evento     DATE,
    cantidad         INT          NOT NULL,
    precio_unitario  DOUBLE       NOT NULL,
    total            DOUBLE       NOT NULL,
    usuario_id       VARCHAR(255) NOT NULL, -- sub del token del comprador
    email            VARCHAR(255),
    estado           VARCHAR(255),          -- CONFIRMADA
    ruta_s3          VARCHAR(255),          -- comprobante PDF en Amazon S3
    fecha_compra     DATETIME(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_compras_compra_id UNIQUE (compra_id)  -- idempotencia: no hay compras duplicadas
);

-- Datos de ejemplo
INSERT INTO eventos (nombre, fecha, precio) VALUES
    ('Concierto Sinfónico de Verano', '2027-01-23', 18000),
    ('Festival de Rock Duoc', '2027-02-14', 25000),
    ('Stand-up Comedy Night', '2027-03-05', 12000);
