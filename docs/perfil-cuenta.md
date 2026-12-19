# US-04 y US-05: perfil y eliminación de cuenta

Implementación local del 28-11-2026. Se conserva arquitectura hexagonal: controlador → ManageAccount → caso de uso → puertos AccountData/AccountIdentity → Firestore/Firebase Auth. Dominio y aplicación no importan frameworks. El frontend conserva adaptadores HTTP/Firebase, stores y componentes construidos con los átomos/moléculas existentes; los formularios no llaman directamente a Firestore.

## Contratos actuales

Todas las rutas están en backend-api, requieren Bearer y perfil COMPLETE. El uid siempre procede de la sesión. El gateway existente dirige estas rutas a API 8080; no se añaden routers a realtime.

| Método y ruta | Entrada | Resultado |
|---|---|---|
| GET /api/v1/me | — | Perfil propio guardado |
| PATCH /api/v1/me | firstName, lastName, username, avatar | 200 perfil con createdAt conservado y updatedAt actualizado |
| POST /api/v1/me/email/check | email | 204 disponible según Auth y perfiles; 409 EMAIL_TAKEN; no reserva ni modifica el correo |
| POST /api/v1/me/email/sync | sin datos de identidad | 200 perfil con correo canónico consultado en Firebase Auth |
| DELETE /api/v1/me | — | 202 `{"status":"DELETION_PENDING"}` tras guardar bloqueo y trabajo durable |

PATCH usa las mismas reglas de ProfileDraft que completar perfil. Rechaza campos extra como uid/email. El username normalizado se reserva y el anterior se libera dentro de la misma transacción que actualiza el perfil. Una colisión devuelve 409 USERNAME_TAKEN sin cambios parciales. Los cambios solo de mayúsculas conservan una única reserva. Otros errores: 400 validación, 401 sesión, 403 cuenta/perfil no disponible y 503 dependencia.

## Correo y cliente

Mi Perfil ofrece un formulario de cambio de correo separado de los datos personales. Configuración utiliza el mismo adaptador. Tras comprobar colisión y política institucional en API, Firebase SDK reautentica mediante contraseña actual o Google y ejecuta verifyBeforeUpdateEmail. Las contraseñas van exclusivamente a Firebase, nunca a Quarkus, Firestore ni logs. El correo anterior sigue vigente hasta confirmar el enlace. La disponibilidad es una comprobación, no una reserva: Firebase mantiene la unicidad al aplicar el cambio.

Al iniciar sesión o abrir Mi Perfil, el cliente llama a /me/email/sync. La API consulta Auth; no confía en un email suministrado por el formulario ni en un claim viejo. La verificación del enlace ocurre en Firebase; la sincronización no inventa una verificación ni cambia el correo de Auth mediante Admin. La lista institucional sigue configurable con APP_ALLOWED_EMAIL_DOMAINS.

La pantalla actualiza CurrentUser solo con la respuesta confirmada y anuncia éxito. Cancelar destruye el formulario sin cambiar el perfil guardado. Carrera/universidad quedan fuera de este contrato y solo se muestran en modo demostración; no se envían ni se simula guardarlos.

Referencia de Firebase: [gestión y reautenticación de usuarios](https://firebase.google.com/docs/auth/web/manage-users), [verifyBeforeUpdateEmail](https://firebase.google.com/docs/reference/js/auth#verifybeforeupdateemail).

## Política de eliminación y consistencia

La baja es irreversible después de confirmar. El modal explica qué se elimina y que la limpieza continúa en segundo plano. Cancelar/Esc cierran el diálogo sin llamar al backend y restauran el foco al disparador. Tras recibir 202 el cliente cierra Firebase y las conexiones y vuelve al Login sin intentar revocar mediante un usuario ya bloqueado/eliminado.

No existe una transacción global entre Auth y Firestore. **202 significa solicitud aceptada y acceso bloqueado, no borrado físico ya completado.** users/{uid}.status pasa a DELETION_PENDING en la misma transacción que crea accountDeletionJobs/{uid}. No se liberan nombres ni se borra primero el perfil: eso permitiría recuperar accidentalmente una cuenta incompleta. Crear salas, unirse y enviar mensajes comprueban también el perfil dentro de sus transacciones para impedir escrituras de peticiones que estaban en vuelo al solicitar la baja.

AccountDeletionWorker procesa trabajos con lease de 120 segundos, páginas de una sala y lotes de hasta 200 documentos. Se ejecuta fuera del event loop y retoma trabajos tras reinicios o fallos:

1. Recorre las salas ordenadas por ID, guardando el cursor. Bloquea las propias como DELETING; borra sus mensajes y membresías antes del documento padre. Esto también borra el historial de otros participantes en las salas del propietario eliminado.
2. En salas de otros estudiantes borra únicamente los mensajes cuyo sender.uid coincide y retira la membresía. Conserva la sala y los mensajes de los demás.
3. Elimina Firebase Auth. USER_NOT_FOUND se considera reintento seguro.
4. En una transacción final libera la reserva si aún pertenece al uid y borra perfil y trabajo. Las credenciales anteriores ya no pueden reconstruir el perfil.

Un fallo conserva el trabajo y el bloqueo para reintentar. No hay botón para cancelar una baja aceptada. La duración depende de todas las salas existentes y el volumen de datos; no se ofrece un plazo fijo. Esta implementación evita un índice collectionGroup adicional al recorrer salas, a cambio de más lecturas: revisar particionado/planificación antes de escalar a un volumen elevado. Los hashes históricos de revocación no contienen uid, correo ni token original y siguen su política de expiración documentada en identidad; no son membresías ni documentos dependientes del perfil.

## Operación y verificación

| Criterio | Estado |
|---|---|
| Edición persistente y mensaje de éxito | Verificado en navegador y Firestore emulado |
| Colisión de username sin cambios parciales | Verificada en navegador y con peticiones concurrentes |
| Colisión de correo | Verificada en API y navegador; reautenticación/verificación con emulador |
| Cancelar edición | Verificado: reaparecen los valores guardados |
| Advertencia, confirmación y vuelta a Login | Verificado; 202 con bloqueo inmediato y limpieza eventual |
| Cancelar/Esc y restauración de foco | Verificado en navegador sin petición destructiva |
| Username liberado y limpieza de salas/mensajes | Verificado en integración con >200 mensajes y reinicio del backend |
| Correo/Google/IAM y cliente publicados | Pendiente externo; no se publicaron cambios |

API posee users, usernames y accountDeletionJobs. La limpieza por privacidad puede eliminar salas/membresías/mensajes bajo la política anterior aunque realtime sea el escritor habitual de mensajes. Las reglas siguen denegando acceso directo desde el navegador. No hay índices compuestos nuevos para estos endpoints; se utilizan índices simples predeterminados y el documento de reserva del username.

Desplegar backend-api y frontend coordinadamente. La cuenta de ejecución necesita lectura/escritura/borrado de entidades Firestore y permisos Firebase Auth de consulta y eliminación (`firebaseauth.users.get`, `firebaseauth.users.delete`). Nunca copiar credenciales a imágenes. Una denegación de Auth deja el trabajo pendiente; corregir IAM y dejarlo reintentar. Monitorizar accountDeletionJobs y errores `Account deletion step failed` del backend. Mantener el worker activo hasta vaciar trabajos antes de retirar el servicio.

Las pruebas locales usan emuladores y usuarios desechables. No se borraron cuentas reales ni se modificó Dokploy/Vercel. La entrega de correo real, Google popup real, IAM de producción y el despliegue público requieren evidencia externa. Resultados detallados en [evidencias](evidencias/perfil-cuenta-local.txt).
