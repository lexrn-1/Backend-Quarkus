# Diagnóstico de latencia y recuperación de medios

Actualización 19-12-2026: la caché de dos segundos para ráfagas fue sustituida por [listeners de autorización compartidos](autorizacion-realtime.md). El sondeo periódico y las señales usan snapshots locales; el resto de este documento describe la corrección previa.

La captura del 21-11-2026 muestra historial fallido, envío sin confirmar y fallo WebRTC. No permite atribuir los tres errores a una sola causa. Los índices de listado de salas no sustituyen el diagnóstico de chat/ICE.

## Cambios locales

- En una sala con conexión activa, el frontend solicita historial directamente mediante `chat:history`, reutilizando el puerto de aplicación y autorización del backend realtime. Las otras pantallas conservan REST y el fallback 404/405. No se eluden fallos de permisos ni dependencias.
- El adaptador Firestore de realtime lee sala, membresía y perfil mediante una petición batch, conservando las validaciones. Antes eran tres lecturas secuenciales por comprobación de acceso; las señales comprueban tanto emisor como receptor. El envío también agrupa las cuatro lecturas de su transacción en una petición, conservando la escritura atómica y la idempotencia.
- Las ráfagas `rtc:signal`/`media:update` reutilizan una comprobación de sesión exitosa de la misma conexión/token durante menos de dos segundos. La expiración se comprueba siempre. Chat, historial y entrada fuerzan comprobación; el chequeo periódico sigue consultando Firebase y desconecta sesiones inválidas. Una revocación puede tardar hasta dos segundos en afectar una ráfaga de medios; no se cachean fallos ni se comparte estado entre conexiones. Membresía se sigue leyendo por operación.
- WebRTC recrea un par fallido como máximo dos veces, con esperas de uno y dos segundos. Salir, desconectarse o la salida del participante cancelan reintentos; un cierre tardío del par anterior no destruye su reemplazo. Un fallo al obtener configuración ICE permite volver a solicitarla al activar medios.
- Los errores de Firestore/Socket incluyen la causa en logs del servidor y conservan mensajes seguros hacia el navegador.

## Despliegue y comprobación externa pendiente

Ver [resultados locales](evidencias/latencia-media-local.txt): 26 pruebas Java, 114 Angular, integración de persistencia/autorización con emuladores y cuatro escenarios de navegador aprobados. Los medios son ficticios en una sola máquina.

Publicar frontend y backend-realtime coordinadamente. La corrección local no modifica el despliegue remoto. El historial REST debe dirigirse a realtime HTTP 8080 y Socket.IO a realtime 9092; consultar compose.gateway.yaml.

En Dokploy configurar `TURN_HOST`, `TURN_PORT`, `TURN_USERNAME` y `TURN_PASSWORD` de un servidor TURN operativo en backend-api, que expone `/api/v1/rtc/config` solo a usuarios autorizados. Definir variables no demuestra que el servidor acepte las credenciales. No publicar sus valores en evidencias. Las credenciales ICE entregadas al navegador deben ser de TURN, nunca claves administrativas Firebase.

Con dos dispositivos en redes diferentes comprobar en las herramientas WebRTC del navegador el par ICE seleccionado y un candidato relay; registrar tiempos y bytes RTP de audio/vídeo. STUN solo no garantiza conexión en todas las redes. Habilitar cámara y micrófono mediante el botón y comprobar permisos del navegador. Si se agotan los reintentos, revisar candidatos, conectividad del TURN y logs; reintentar indefinidamente no corrige un relay inaccesible.

Si falla chat, registrar ruta, estado y duración de `messages`, ack de `chat:history`/`chat:send` y logs `Socket operation=... failed` / `Firestore collaboration operation failed`, sin tokens ni mensajes privados. No se ha demostrado aún la causa exacta del fallo del historial publicado ni audio/vídeo real entre redes.
