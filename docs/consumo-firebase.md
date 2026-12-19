# Auditoría de consumo Firebase — 19-12-2026

Actualización: el polling de autorización de salas activas también se corrigió. Ver [listeners compartidos de autorización](autorizacion-realtime.md). Los 3.600 reads/hora/conexión son el comportamiento anterior, no el esperado tras desplegar esta versión.

Se revisaron backend-api, backend-realtime y frontln. Las cantidades siguientes son **estimaciones derivadas del código**, no mediciones de facturación del proyecto publicado. No se consultaron ni modificaron datos reales.

## Causa principal: trabajo en reposo

Una consulta vacía tiene un cargo mínimo de una lectura. El nivel gratuito incluye 50.000 lecturas/día por base elegible; no se aplica por microservicio. Agrupar documentos mediante getAll reduce viajes de red, pero sigue leyendo cada documento. Referencia: [facturación de Firestore](https://firebase.google.com/docs/firestore/pricing).

Con una instancia de cada servicio y ejecución continua durante 24 horas:

| Operación anterior | Cadencia | Consumo estimado en reposo |
|---|---|---|
| AccountDeletionWorker: accountDeletionJobs | Cada 1 s | 86.400 consultas vacías/día |
| RoomDeletionWorker: roomDeletionJobs | Cada 2 s | 43.200 consultas vacías/día |
| Healthcheck Docker de API y realtime: /q/health/ready | Cada 15 s por contenedor | Hasta unas 11.520 lecturas/día adicionales |
| Socket abierto tras salir de una sala | Cada 5 s: perfil + token revocado | Unas 34.560 lecturas/día por conexión olvidada |

Solo colas vacías y dos healthchecks podían rondar 141.120 lecturas/día sin usuarios. Réplicas, reinicios y monitores externos pueden incrementar el total. Esta carga basta por sí sola para superar la cuota gratuita; no prueba qué porcentaje exacto del consumo publicado provino de cada operación.

## Correcciones aplicadas

- Las colas usan espera progresiva hasta APP_JOB_IDLE_MAX_SECONDS=300 cuando están vacías, fallan o solo contienen trabajos con lease vigente. El temporizador local sigue ejecutándose, pero no consulta Firebase durante la espera. En reposo estable, cada cola pasa a unas 288 consultas/día más el arranque. Crear una baja/sala en esta instancia despierta su worker después de confirmar la transacción; los trabajos que avanzan mantienen su ritmo anterior. Un trabajo que llega por otra instancia puede esperar hasta cinco minutos para ser descubierto; los trabajos existentes se buscan al arrancar. No se desactiva la limpieza recuperable.
- Docker comprueba /q/health/live, que no consulta Firestore. /q/health/ready mantiene la comprobación de acceso y el listener realtime, pero comparte el resultado de Firestore entre peticiones durante APP_FIREBASE_READINESS_CACHE_SECONDS=60. Los resultados DOWN se conservan cinco segundos para recuperarse pronto. Readiness puede tardar hasta 60 segundos en reflejar una caída de Firestore; las operaciones de negocio y sus permisos siguen comprobándose normalmente.
- El frontend desconecta Socket.IO al salir de su sala/conversación. La desconexión elimina presencia en servidor y detiene verificaciones Firebase para esa conexión. Volver a entrar crea una conexión nueva. Salir de una sala anterior no desconecta una sala diferente ya activa.
- ChatStore evita volver a consultar el historial inmediatamente después de cargarlo. Conserva recuperación por snapshot/reconexión, foco y paginación; los mensajes recibidos mientras llega el historial se fusionan sin duplicarse.

Con las colas vacías, sin usuarios y sin monitores externos, el coste permanente corregido queda aproximadamente en 600 consultas/día por instancia API, contando el calentamiento de las dos colas. Si un monitor consulta readiness continuamente, el caché añade como máximo unas 1.440 lecturas/día por servicio saludable (unos 2.880 entre ambos), más arranques. No es un presupuesto global: usuarios, trabajos reales, réplicas, mensajes y listados se suman.

## Consumo restante mientras se utiliza la aplicación

| Flujo | Lecturas relevantes |
|---|---|
| Socket dentro de una sala | La validación de perfil, revocación y acceso usa snapshots compartidos; no relee documentos por cada ciclo de 5 s. Quedan apertura/cambios/reconexiones de listeners y consultas Firebase Auth compartidas por uid. |
| rtc:signal | Comprueba acceso observado del emisor y receptor en memoria. Cada candidato ya no dispara seis lecturas de acceso. Los medios WebRTC no se almacenan en Firestore. |
| media:update | Comprueba sesión y acceso observado en memoria. |
| chat:send | Valida sesión observada; la transacción lee sala, miembro, perfil y mensaje para idempotencia; después vuelve a leer el mensaje persistido. Los reintentos de transacciones pueden sumar lecturas. |
| Historial | Lee acceso y los documentos devueltos, con un documento adicional para detectar más páginas. Abrir múltiples veces, foco, reconexión y paginar suman consultas. |
| REST privado | Comprueba revocación y perfil antes de la operación. Algunos casos de uso vuelven a consultar el perfil. |
| Listado owned | Documentos de salas, más autenticación. |
| Listado member | Membresías y una lectura de la sala de cada resultado, más autenticación. El cliente recorre todas las páginas de 50. |
| Login / Mi Perfil | /session y /me/email/sync consultan identidad y perfil; la sincronización solo escribe si cambia el correo. |
| Baja de cuenta | Recorre salas, lee mensajes/membresías y borra en lotes; también avanza un trabajo durable. Es consumo de una operación confirmada. |

Se conservan el ciclo local de seguridad de cinco segundos y los permisos por evento. Ahora consultan listeners compartidos por documento y el estado administrativo de Auth compartido por uid; se cierran los recursos al terminar su uso. No se abrió Firestore al navegador. El coste restante depende de altas, cambios, reconexiones y operaciones reales; no se garantiza consumo gratuito ilimitado. Detalles y límites en [autorización realtime](autorizacion-realtime.md).

## Frontend

No se encontraron imports de firebase/firestore, onSnapshot, getDoc ni getDocs en el código del cliente. El SDK se usa para Auth; las lecturas de negocio pasan por los microservicios. Los intervalos del reloj del dashboard (30 s) y de la sala (1 s) solo actualizan señales locales: no son polling de Firebase. El socket refresca su conexión a los 50 minutos; no cada segundo. El shell solicita listados de salas/conversaciones al entrar y el usuario puede recargarlos. Esos listados y el historial contribuyen a las lecturas cuando hay navegación, pero no explican las consultas vacías permanentes de los workers.

## Despliegue y comprobación

Publicar ambas imágenes y el frontend para activar todos los cambios. Compose y .env.example exponen:

```dotenv
APP_JOB_IDLE_MAX_SECONDS=300
APP_FIREBASE_READINESS_CACHE_SECONDS=60
```

Revisar que Dokploy o un monitor no fuerce una frecuencia excesiva sobre /q/health/ready; Docker usa live y readiness sigue disponible por separado. No reducir el intervalo de las colas a un segundo en producción si el objetivo es ahorrar cuota.

En Firebase Console → Firestore → Uso, comparar la pendiente de lecturas antes y después con todos los navegadores cerrados durante al menos diez minutos. Después comparar una sala abierta y el mismo navegador tras salir al dashboard. Registrar número de réplicas y monitores. Esa medición separará el coste base del coste por sesión. La cuota diaria ya consumida no se recupera con el despliegue: Firebase indica que se restablece alrededor de medianoche del Pacífico.

Resultados locales: [evidencia de verificación](evidencias/consumo-firebase-local.txt).
