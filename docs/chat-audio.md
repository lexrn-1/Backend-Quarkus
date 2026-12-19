# Corrección de mensajería y micrófono

## Diagnóstico y alcance

El 19-11-2026 el OpenAPI público ya incluía salas. Una consulta sin token al historial `/api/v1/rooms/{uuid}/messages` devolvió el mensaje de autenticación de backend-api (`Sesión inválida o expirada`), en lugar del propio de backend-realtime. Esto es un indicio de que el gateway sigue enviando ese recurso a API. La ruta de historial REST debe ir a realtime HTTP 8080; `/socket.io/` a realtime 9092. Las demás operaciones de salas van a API 8080. No se modificó el despliegue remoto.

La carga fallida de historial deshabilitaba el compositor, aunque el socket estuviera autenticado y dentro de la sala. Además, las actualizaciones de dispositivos se enviaban sin reintentar errores y una respuesta de admisión tardía podía sobrescribir deltas de presencia/micrófono más recientes. La reproducción remota solo llamaba play al cambiar el objeto stream, sin reaccionar a pistas de audio añadidas después.

## Cambios

- Historial REST conserva su contrato. Si responde 404/405, el cliente solicita `chat:history` por el socket autenticado. No se usa este fallback para 401, 403 o fallos de dependencia 5xx. El interceptor global normaliza errores HTTP y el adaptador reconoce también esos errores normalizados.
- `chat:history` reutiliza Collaboration.history y el mismo repositorio de Firestore. No duplica lógica de negocio ni abre acceso directo del navegador a Firestore. Valida sesión, perfil, membresía, límites y cursores. El payload solo permite limit, before y after; no acepta uid.
- Si no se puede recuperar historial pero el usuario sigue conectado a la sala, los mensajes nuevos siguen funcionando. Se muestra aviso y reintento de historial sin perder el borrador. Cerrar/desautorizar la sesión sigue bloqueando el envío.
- Los estados de micrófono/cámara se derivan de pistas vivas, habilitadas y no silenciadas por la fuente. Una pista terminada se puede volver a capturar. Un fallo al solicitar otro dispositivo no apaga artificialmente el indicador de uno que sigue activo.
- RoomMediaStateService agrupa cambios en vuelo, espera ack, reintenta errores y republica el estado al cambiar connectionId. Una salida cancela reintentos. La interfaz muestra fallos de sincronización, en vez de descartarlos silenciosamente.
- El snapshot/ack de entrada conserva deltas posteriores. El grid no cambia el orden de las tarjetas cada vez que cambia el micrófono; el indicador activo se muestra en verde.
- Los streams remotos incorporan pistas añadidas después de conectar. La molécula MediaStream reintenta reproducción al recibir pistas/metadata/unmute y ofrece «Activar audio» si el navegador exige interacción. Ignora promesas de reproducción de streams ya sustituidos; no elude la política del navegador.
- Socket.IO intenta WebSocket directamente y permite fallback a polling cuando falla el transporte inicial. Los medios siguen siendo WebRTC; no se envía audio por Socket.IO.

## Contrato añadido, versión 1

```json
{"v":1,"roomId":"UUID","payload":{"limit":30,"before":"cursor opcional"}}
```

Evento: `chat:history`. También admite after para recuperación, excluyente con before. Ack `{ok:true,data:{items,nextCursor}}` o `{ok:false,error:{code,message}}`. Límite 1–100, por defecto 30. Mismos mensajes, orden createdAt/ID y cursores exclusivos vinculados a la sala que REST. Leer historial requiere membresía; no exige abrir una nueva presencia.

## Pruebas y despliegue

Consultar [evidencia de la corrección](evidencias/chat-audio-local.txt). Las pruebas usan Auth/Firestore emulados y medios ficticios; no alteran usuarios ni mensajes reales.

Publicar de forma coordinada backend-realtime y frontend: un realtime anterior no conoce chat:history. Corregir también el router REST del gateway según compose.gateway.yaml para otros consumidores del contrato HTTP. No hace falta cambiar reglas Firestore, colecciones, índices o enviar credenciales TURN al repositorio.

Después de desplegar, probar dos navegadores/dispositivos: chat, recarga de historial, micrófono activado después de ingresar sin cámara, indicador remoto, mute/unmute y reconexión conservando el micrófono. Para probar audio entre redes diferentes hacen falta credenciales TURN válidas y comprobar candidatos relay. Estas pruebas externas no se sustituyen con la ejecución local.
