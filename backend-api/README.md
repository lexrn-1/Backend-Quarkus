# backend-api

Aplicación independiente dentro del agregador Maven del repositorio. Consultar [arranque general](../README.md), [configuración](../docs/microservicios.md) y [contratos implementados](../docs/contratos.md).

Desde la raíz: `./mvnw -pl backend-api clean verify`. JAR: `java -jar backend-api/target/quarkus-app/quarkus-run.jar`; configurar Firebase según la [guía](../docs/firebase.md). Sin acceso a Firestore, readiness queda DOWN.

Dockerfile requiere contexto raíz: `docker build -f backend-api/Dockerfile -t backend-api:local .`. La imagen usa HTTP 8080; ver [Dokploy](../docs/dokploy.md) para configuración productiva.

Posee perfiles, usernames, salas/membresías y jobs de eliminación; publica configuración ICE autenticada. Escribe mensajes solo para su limpieza al borrar una sala o cuenta. Ver [contratos de colaboración](../docs/salas-chat.md) y [US-04/05: edición, correo y baja recuperable](../docs/perfil-cuenta.md).
