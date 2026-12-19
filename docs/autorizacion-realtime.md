# Autorización realtime sin polling de documentos

Corrección del 19-12-2026. El cálculo anterior de 3.600 lecturas/hora/conexión correspondía a consultar cinco documentos cada cinco segundos. Esa ruta de lecturas periódicas se sustituye por estado derivado de listeners compartidos en backend-realtime.

## Flujo y responsabilidades

El handshake sigue verificando el ID token con Firebase Admin y comprobando revocación, perfil completo y estado de Auth antes de admitir al cliente. Cada conexión retiene un watch de sesión y lo libera al desconectarse. Los puertos TokenVerifier y CollaborationRepository expresan el ciclo de vida sin importar SDKs en dominio/aplicación.

DocumentSubscriptions mantiene un solo listener por ruta Firestore dentro de cada instancia:

- users/{uid}: compartido entre tokens, conexiones y salas del mismo usuario.
- revokedTokens/{tokenHash}: compartido por las conexiones que utilizan ese token.
- rooms/{id}: compartido entre participantes y el observador de cambios/cierre de sala.
- rooms/{id}/members/{uid}: compartido por conexiones del mismo usuario en esa sala.

SharedSubscriptions cuenta referencias y exige el primer snapshot válido antes de permitir acceso. Un error terminal, una suscripción cerrada o un estado no inicializado no reutilizan un permiso anterior. La última referencia cierra el listener; callbacks de una generación anterior no actualizan la siguiente. El shutdown cierra los recursos restantes.

CollaborationUseCases retiene watches de acceso al admitir presencias. Validación periódica, media:update y rtc:signal consultan el estado local de esos watches; no ejecutan get/getAll de acceso por cada ciclo/candidato. Se conservan checks de emisor y receptor y aislamiento de sala. Rechazar una séptima presencia, salir, cambiar de sala, eliminarla y cerrar el servicio libera sus referencias. Historial REST y persistencia de mensajes conservan lecturas y transacciones frescas.

## Expiración, revocación y fallos

El ciclo de cinco segundos sigue ejecutándose fuera del event loop. Comprueba expiración local, estado observado de perfil/token/membresía y estado administrativo de Firebase Auth. No vuelve a leer los cinco documentos Firestore.

Firebase Auth se consulta mediante getUser con un resultado compartido por uid durante un máximo de cinco segundos. Se compara tokensValidAfter con auth_time de cada sesión y se rechazan cuentas deshabilitadas o borradas. Un fallo de Auth no reutiliza un éxito anterior. Esto conserva llamadas a la API de Firebase Auth, con sus propias cuotas; no son lecturas de documentos Firestore. Un cambio administrativo puede tardar el ciclo local y el tiempo de la llamada en provocar la desconexión.

Los cambios Firestore se aplican al recibir snapshots. Se rechazan permisos retirados al comprobar eventos y se desconecta la conexión inactiva en el siguiente ciclo. Los listeners dependen de la entrega/reconexión del SDK; no constituyen una garantía de propagación instantánea ante particiones de red. Ante un error terminal del listener se falla de forma cerrada. No se añadió un TTL global que autorice después de un error ni se abrieron reglas de cliente.

## Qué se ahorra y qué sigue consumiendo

Una sala estable deja de causar 720 rondas de cinco lecturas por conexión/hora. Los 720 chequeos usan memoria; las aperturas de suscripción se comparten por documento. Esto no significa cero consumo total:

- El handshake y la admisión siguen realizando validaciones iniciales.
- Los listeners leen el estado inicial y los cambios; las reconexiones pueden generar nuevas lecturas.
- Mensajes, historial, listados, transacciones, readiness y trabajos de eliminación siguen sus costes propios.
- Varias instancias de realtime tienen sus propios listeners y cachés; el ahorro no implica coordinación distribuida de presencia.

Referencias: [listeners Firestore](https://firebase.google.com/docs/firestore/query-data/listen), [facturación de listeners](https://firebase.google.com/docs/firestore/pricing#listening_to_query_results), [consulta administrativa de usuarios](https://firebase.google.com/docs/auth/admin/manage-users#retrieve_user_data).

## Despliegue y pruebas

No cambian los contratos REST/Socket.IO, las variables, las reglas o los índices. Esta corrección se activa publicando backend-realtime. Las correcciones previas de consumo en reposo requieren además actualizar API y frontend. No se publicaron servicios durante la implementación.

La verificación local cubre suscripciones compartidas, 720 comprobaciones sin reapertura, invalidación, errores, liberación de recursos y seguridad con Firebase emulado. Las pruebas de integración ejercitan dos conexiones de un uid/token, retirada de membresía, logout, perfil pendiente, Auth deshabilitado/borrado/revocado y expiración sin enviar otro evento. Ver [evidencia](evidencias/autorizacion-realtime-local.txt). El consumo facturado del despliegue real sigue pendiente de medición en Firebase Console.
