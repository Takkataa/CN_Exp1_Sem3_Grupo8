# Tickets Service

Microservicio Spring Boot para un **Sistema de Gestión de Reservas de Eventos con Tickets**. Genera un ticket en PDF por cada reserva, lo guarda temporalmente en **Amazon EFS**, lo sube a **Amazon S3** organizado por evento y usuario, y expone una API REST para administrarlos. Se despliega automáticamente en **EC2** con **GitHub Actions** y **Docker Hub** en cada push a `main`.

> Actividad sumativa grupal "Construyendo y desplegando una solución Cloud Native" — Desarrollo Cloud Native (CDY2204), Duoc UC.

**Integrantes:** Angel Araya González · [Compañero/a]

---

## Semana 8: colas con RabbitMQ

Todo el sistema de tickets envía sus datos a **RabbitMQ**, que corre en un contenedor Docker en la misma EC2 (`docker-compose.yml`).

| Cola | Qué recibe |
|---|---|
| `tickets.cola` (cola 1) | Los datos de cada ticket generado, subido a S3, modificado o eliminado |
| `tickets.errores` (cola 2) | Los tickets que fallaron (por ejemplo, precio negativo) y los mensajes que no se pudieron procesar, con el motivo |

- **Productor** (`ColaProductorService`): publica en la cola 1; si un ticket falla, publica en la cola 2.
- **Consumidor** (`ColaConsumidorService`): el endpoint `POST /api/tickets/cola/procesar` lee todos los mensajes de la cola 1 y los guarda en la tabla nueva **`ticket_procesado`** (MySQL en RDS). Lo que no se puede guardar va a la cola 2.
- `GET /api/tickets/cola/estado` muestra cuántos mensajes hay en cada cola y `GET /api/tickets/cola/procesados` muestra la tabla.
- Consola web de RabbitMQ: `http://<elastic-ip>:15672` (puerto abierto solo para la IP del equipo).

**Roles:** `cliente` solo puede usar los 3 endpoints de descarga, y solo para **sus propios tickets** (el `usuarioId` del ticket debe ser igual al `sub` del token); `admin` usa el resto de los endpoints.

**Pipeline:** antes de construir la imagen se ejecutan 16 pruebas automáticas que no necesitan AWS:
- `SeguridadYColasTest` (8): 401 sin token, 403 por rol, 403 por dueño, ticket inválido a la cola 2 y consumo de la cola.
- `TicketServiceTest` (8): generar (PDF + S3 + cola), falla de S3 a la cola de errores, ZIP solo con tickets en S3, modificar, eliminar, ticket inexistente y estadísticas de ventas y reservas.

Scripts de la base de datos: `db/01_tablas.sql`. Colección de Postman: `CN_Sem8_Postman.postman_collection.json`.

---

## Semana 6: API Gateway + Azure AD B2C

Desde la Semana 6 la API ya no se consume directo en la EC2: todas las rutas están registradas en **AWS API Gateway (HTTP API)**, que valida el token con un **JWT authorizer** de **Azure AD B2C**. El backend vuelve a validar el token con **Spring Security** (firma, issuer, audience, expiración) y aplica permisos por rol.

```
Postman --Bearer id_token--> API Gateway (JWT authorizer Azure AD B2C) --> EC2 :8080 (Spring Security)
```

| Rol (`extension_ticketRole`) | Permisos |
|---|---|
| `admin` | Todo: generar, consultar, subir, descargar, modificar, eliminar, historial y estadísticas |
| `cliente` | Generar, consultar, subir a S3 y descargar |

Respuestas de seguridad: **401** sin token o con token inválido; **403** si el rol no tiene permiso.

Nuevos endpoints: `GET /api/tickets/usuario/{usuarioId}/descargar` y `GET /api/tickets/evento/{eventoId}/descargar` (ZIP con los PDF desde S3).

Nuevas variables de entorno / secrets: `AZURE_B2C_ISSUER` (formato tfp), `AZURE_B2C_JWKS_URI`, `AZURE_B2C_CLIENT_ID` y opcional `AZURE_B2C_ROLE_CLAIM` (por defecto `extension_ticketRole`).

Archivos de apoyo: `aws/api-gateway-openapi.yaml` (importable en API Gateway) y `CN_Sem6_Postman.postman_collection.json`.

---

## Índice

1. [Arquitectura](#arquitectura)
2. [Tecnologías](#tecnologías)
3. [Estructura del proyecto](#estructura-del-proyecto)
4. [Modelo de datos](#modelo-de-datos)
5. [Almacenamiento de los PDF](#almacenamiento-de-los-pdf)
6. [Endpoints](#endpoints)
7. [Configuración](#configuración)
8. [Ejecución local](#ejecución-local)
9. [Despliegue automatizado (CI/CD)](#despliegue-automatizado-cicd)
10. [Infraestructura en AWS](#infraestructura-en-aws)

---

## Arquitectura

```mermaid
flowchart LR
    dev[Desarrollador] -- git push main --> gh[GitHub Actions]
    gh -- docker build + push --> hub[(Docker Hub)]
    gh -- SSH: docker pull + run --> ec2

    subgraph AWS
        ec2[EC2 Ubuntu<br/>contenedor tickets-service :8080]
        efs[(Amazon EFS<br/>almacenamiento temporal)]
        s3[(Amazon S3<br/>almacenamiento definitivo)]
        rds[(Amazon RDS MySQL<br/>database-1)]
        ec2 -- NFS /mnt/efs --> efs
        ec2 -- AWS SDK / LabRole --> s3
        ec2 -- JDBC 3306 --> rds
    end

    cliente[Cliente / Postman] -- HTTP REST --> ec2
```

**Flujo al generar un ticket:**

1. El cliente envía `POST /api/tickets` con evento, usuario y precio.
2. El ticket se guarda en RDS para obtener su id.
3. Se genera el PDF en el EFS: `/{eventoId}/{usuarioId}/ticket-000001.pdf`.
4. El PDF se sube automáticamente a S3 con la misma estructura.
5. Las rutas de EFS y S3 quedan registradas en la base de datos.

Al **modificar** un ticket, el PDF se regenera y se reemplaza en S3. Al **descargarlo**, se obtiene desde S3. Al **eliminarlo**, se borra de S3, del EFS y de la base de datos.

---

## Tecnologías

| Componente | Tecnología |
|---|---|
| Lenguaje | Java 21 |
| Framework | Spring Boot 4.1 (Web MVC, Data JPA, Validation) |
| Base de datos | MySQL en Amazon RDS |
| Generación de PDF | OpenPDF 1.3 |
| Almacenamiento | Amazon EFS (temporal) y Amazon S3 (definitivo), AWS SDK for Java v2 |
| Contenedor | Docker (imagen multi-stage) |
| CI/CD | GitHub Actions + Docker Hub |
| Cómputo | Amazon EC2 (Ubuntu) |
| Utilidades | Lombok |

---

## Estructura del proyecto

```
tickets-service/
├── .github/workflows/deploy.yml   # Pipeline CI/CD
├── Dockerfile                     # Imagen multi-stage (Maven -> JRE 21)
├── pom.xml
└── src/main/
    ├── java/cl/duoc/tickets_service/
    │   ├── TicketsServiceApplication.java
    │   ├── config/S3Config.java              # Cliente de S3
    │   ├── controller/TicketController.java  # Endpoints REST
    │   ├── dto/                              # Objetos de entrada y salida
    │   │   ├── TicketRequest.java
    │   │   ├── TicketUpdateRequest.java
    │   │   └── EstadisticasEventoResponse.java
    │   ├── exception/TicketNotFoundException.java  # Respuesta 404
    │   ├── model/Ticket.java                 # Entidad JPA
    │   ├── repository/TicketRepository.java  # Consultas a la base de datos
    │   └── service/
    │       ├── TicketService.java            # Lógica de negocio y PDF
    │       └── S3Service.java                # Operaciones con S3
    └── resources/application.properties
```

---

## Modelo de datos

Tabla `tickets`:

| Campo | Tipo | Descripción |
|---|---|---|
| `id` | Long | Identificador autoincremental |
| `eventoId` | String | Evento al que pertenece (obligatorio) |
| `usuarioId` | String | Usuario dueño del ticket (obligatorio) |
| `precio` | Double | Precio del ticket |
| `estado` | String | `RESERVADO` (por defecto), `VENDIDO` o `CANCELADO` |
| `fechaCreacion` | LocalDateTime | Se asigna automáticamente al crear |
| `nombreArchivo` | String | Nombre del PDF, por ejemplo `ticket-000001.pdf` |
| `rutaEfs` | String | Ruta del PDF en el EFS |
| `rutaS3` | String | Clave del PDF en el bucket de S3 |

---

## Almacenamiento de los PDF

Los PDF usan la misma organización por **evento** y **usuario** en ambos almacenamientos:

```
EFS  (/mnt/efs/tickets en la EC2)        S3  (bucket)
└── evento123/                           └── evento123/
    ├── usuarioX/                            ├── usuarioX/
    │   └── ticket-000001.pdf                │   └── ticket-000001.pdf
    └── usuarioY/                            └── usuarioY/
        └── ticket-000002.pdf                    └── ticket-000002.pdf
```

- **EFS** es el almacenamiento temporal donde se genera el archivo. Lo comparten las instancias y persiste aunque se reemplace el contenedor.
- **S3** es el almacenamiento definitivo, desde donde se descargan los tickets.

---

## Endpoints

URL base: `http://<IP_EC2>:8080/api/tickets`

| Método | Ruta | Descripción | Respuesta |
|---|---|---|---|
| `POST` | `/` | Genera un ticket, crea su PDF en EFS y lo sube a S3 | 201 |
| `POST` | `/{id}/subir` | Sube (o vuelve a subir) a S3 el PDF de un ticket | 200 |
| `GET` | `/{id}` | Obtiene un ticket | 200 / 404 |
| `GET` | `/{id}/descargar` | Descarga el PDF desde S3 | 200 / 404 |
| `GET` | `/evento/{eventoId}` | Lista los tickets de un evento | 200 |
| `GET` | `/evento/{eventoId}/descargar` | ZIP con los PDF del evento (desde S3) | 200 / 404 |
| `GET` | `/usuario/{usuarioId}/descargar` | ZIP con los PDF del usuario (desde S3) | 200 / 404 |
| `GET` | `/usuario/{usuarioId}` | Lista los tickets de un usuario | 200 |
| `GET` | `/historial` | Historial con filtros opcionales | 200 |
| `GET` | `/estadisticas` | Estadísticas de todos los eventos | 200 |
| `GET` | `/evento/{eventoId}/estadisticas` | Estadísticas de un evento | 200 |
| `PUT` | `/{id}` | Modifica precio y/o estado; regenera el PDF y lo reemplaza en S3 | 200 / 404 |
| `DELETE` | `/{id}` | Elimina el ticket de S3, EFS y la base de datos | 204 / 404 |

Si los datos enviados no son válidos, la API responde **400 Bad Request**.

### Generar un ticket

```http
POST /api/tickets
Content-Type: application/json

{
  "eventoId": "evento123",
  "usuarioId": "usuarioX",
  "precio": 15000
}
```

Validaciones: `eventoId` y `usuarioId` son obligatorios y solo admiten letras, números, `-` y `_`. `precio` es obligatorio y debe ser mayor a 0.

Respuesta `201 Created`:

```json
{
  "id": 1,
  "eventoId": "evento123",
  "usuarioId": "usuarioX",
  "nombreArchivo": "ticket-000001.pdf",
  "rutaEfs": "/app/efs/evento123/usuarioX/ticket-000001.pdf",
  "rutaS3": "evento123/usuarioX/ticket-000001.pdf",
  "precio": 15000.0,
  "estado": "RESERVADO",
  "fechaCreacion": "2026-11-09T10:30:00"
}
```

### Modificar un ticket

Ambos campos son opcionales; solo se cambian los que se envían.

```http
PUT /api/tickets/1
Content-Type: application/json

{
  "estado": "VENDIDO",
  "precio": 18000
}
```

### Historial con filtros

Todos los filtros son opcionales y combinables. Las fechas van en formato `yyyy-MM-dd` y son inclusivas. Los resultados vienen del más reciente al más antiguo.

```http
GET /api/tickets/historial?eventoId=evento123&usuarioId=usuarioX&estado=VENDIDO&desde=2026-11-01&hasta=2026-11-30
```

### Estadísticas por evento

```http
GET /api/tickets/evento/evento123/estadisticas
```

```json
{
  "eventoId": "evento123",
  "totalTickets": 5,
  "reservados": 2,
  "vendidos": 2,
  "cancelados": 1,
  "montoVendido": 33000.0,
  "montoReservado": 30000.0
}
```

`GET /api/tickets/estadisticas` devuelve una lista con este mismo formato, una entrada por evento.

---

## Configuración

La aplicación se configura con variables de entorno. Las credenciales nunca se guardan en el código.

| Variable | Descripción | Ejemplo |
|---|---|---|
| `DB_URL` | URL JDBC de la base de datos | `jdbc:mysql://<endpoint-rds>:3306/ticketsdb?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC` |
| `DB_USER` | Usuario de la base de datos | `admin` |
| `DB_PASSWORD` | Contraseña de la base de datos | — |
| `AWS_S3_BUCKET` | Nombre del bucket de S3 | `tickets-duoc-xxxx` |
| `AWS_REGION` | Región de AWS (opcional) | `us-east-1` (por defecto) |
| `EFS_PATH` | Carpeta donde se generan los PDF (opcional) | `/app/efs` (por defecto `./efs-local/tickets`) |

**Credenciales de AWS:** el SDK usa su cadena de credenciales por defecto. En la EC2 las obtiene del rol IAM de la instancia (**LabRole**). En local se pueden usar las variables `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY` y `AWS_SESSION_TOKEN`.

---

## Ejecución local

Requisitos: Java 21, una base de datos MySQL accesible y un bucket de S3.

```powershell
# Windows PowerShell
$env:DB_URL="jdbc:mysql://localhost:3306/ticketsdb?createDatabaseIfNotExist=true&useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC"
$env:DB_USER="root"
$env:DB_PASSWORD="..."
$env:AWS_S3_BUCKET="..."
$env:AWS_ACCESS_KEY_ID="..."
$env:AWS_SECRET_ACCESS_KEY="..."
$env:AWS_SESSION_TOKEN="..."

.\mvnw.cmd spring-boot:run
```

La API queda en `http://localhost:8080/api/tickets`. En local, los PDF se generan en la carpeta `efs-local/` del proyecto.

---

## Despliegue automatizado (CI/CD)

El workflow [`.github/workflows/deploy.yml`](.github/workflows/deploy.yml) se ejecuta en cada push a `main` (o manualmente desde la pestaña *Actions*):

1. **build-and-push:** construye la imagen con el [`Dockerfile`](Dockerfile) y la publica en Docker Hub con las etiquetas `latest` y el hash del commit.
2. **deploy:** se conecta por SSH a la EC2, descarga la imagen nueva, reemplaza el contenedor `tickets-service` y limpia las imágenes antiguas.

El contenedor se levanta con:

- Puerto `8080` expuesto.
- El EFS (`/mnt/efs/tickets`) montado en `/app/efs`.
- `--restart unless-stopped`, para que vuelva a iniciar si la EC2 se reinicia.

**Secrets requeridos** en *Settings → Secrets and variables → Actions*:

| Secret | Descripción |
|---|---|
| `DOCKERHUB_USERNAME` | Usuario de Docker Hub |
| `DOCKERHUB_TOKEN` | Token de acceso de Docker Hub (Read & Write) |
| `EC2_HOST` | IP pública de la EC2 |
| `EC2_SSH_KEY` | Llave privada `.pem` de la EC2 |
| `DB_URL`, `DB_USER`, `DB_PASSWORD` | Conexión a RDS |
| `AWS_S3_BUCKET` | Nombre del bucket |

---

## Infraestructura en AWS

| Recurso | Configuración |
|---|---|
| **EC2** | Ubuntu con Docker. Rol IAM **LabRole**. Límite de saltos de metadatos (IMDS) = 2, para que el contenedor pueda usar el rol. |
| **EFS** | En la misma VPC que la EC2, montado en `/mnt/efs` (persistente vía `/etc/fstab`). |
| **S3** | Bucket privado (acceso público bloqueado) en `us-east-1`. |
| **RDS** | MySQL (`database-1`). |

**Security groups:**

| Destino | Puerto | Origen |
|---|---|---|
| EC2 | 22 (SSH) | GitHub Actions / administración |
| EC2 | 8080 (API) | Clientes |
| EFS | 2049 (NFS) | Security group de la EC2 |
| RDS | 3306 (MySQL) | Security group de la EC2 |

**Montaje del EFS en la EC2:**

```bash
sudo apt update && sudo apt install -y docker.io nfs-common
sudo usermod -aG docker ubuntu
sudo mkdir -p /mnt/efs
sudo mount -t nfs4 -o nfsvers=4.1 <ID_EFS>.efs.us-east-1.amazonaws.com:/ /mnt/efs
echo "<ID_EFS>.efs.us-east-1.amazonaws.com:/ /mnt/efs nfs4 nfsvers=4.1,_netdev 0 0" | sudo tee -a /etc/fstab
sudo mkdir -p /mnt/efs/tickets
```

## Examen (EFT): venta de entradas con BFF

Plataforma de venta de entradas: el administrador agrega eventos (nombre, fecha y precio) y el cliente
elige un evento y la cantidad de entradas, y recibe un resumen con el precio unitario y el total.

| Componente | Función |
|---|---|
| `bff-service/` (puerto 8081) | BFF del frontend. **Produce** las compras en `compras.solicitudes` y **consume** `compras.confirmadas`. Sirve el frontend en `/app/` |
| `tickets-service` (raíz, puerto 8080) | Eventos, compras y tickets. Su `@RabbitListener` procesa las compras, sube el comprobante PDF a S3 y guarda en MySQL |
| RabbitMQ (Docker) | Colas `compras.solicitudes`, `compras.solicitudes.dlq`, `compras.confirmadas`, `tickets.cola`, `tickets.errores` |
| Azure AD B2C | Login del frontend (MSAL) y access tokens con el scope `tickets.access` |
| API Gateway | 36 rutas con autorizador JWT (scope obligatorio) y cabecera secreta `X-Origin-Secret` |

Mejoras de resiliencia y seguridad (retroalimentación de la Sumativa 3):

- Consumidor automático con `@RabbitListener`, además de los endpoints de consumo.
- Reintentos con backoff exponencial (1 s, 2 s) y DLQ cuando se agotan.
- ACK manual: el mensaje se confirma solo después de guardarse en la base de datos.
- Idempotencia: `compra_id` y `mensaje_id` únicos; un mensaje repetido no duplica registros.
- El rol ya no se elige al registrarse: todo usuario nuevo es cliente y el rol admin lo asigna el administrador del tenant.
- Solo se aceptan access tokens (claim `scp`); un ID token recibe 401.
- La EC2 rechaza con 403 las llamadas que no pasan por API Gateway.
- Monitoreo con Spring Boot Actuator (`/actuator/health`) y el estado de las colas (`/api/compras/colas/estado`).

Pruebas: `mvnw test` (tickets-service) y `cd bff-service && mvnw test` (BFF).
Colección de Postman: `CN_Examen_Postman.postman_collection.json`.
