# Bloqueo con reflexión

## Cambios de seguridad y fiabilidad

- `data.json` se escribe mediante archivo temporal y `fsync`; se conserva `data.json.bak`.
- Si el JSON principal está dañado, la app intenta recuperar la copia. Si ambas copias están dañadas, no crea una base vacía ni sobrescribe los datos.
- En Ajustes puedes exportar e importar reflexiones, historial, programaciones y sesión mediante un respaldo JSON. La importación reemplaza los datos JSON actuales. Las fotos y vídeos no se incluyen en ese JSON; para trasladarlos usa la copia de seguridad de Android o copia la carpeta multimedia por separado.
- Las rutas recibidas por `MainActivity` se validan mediante lista blanca y los valores JavaScript se codifican con `JSONObject.quote`.
- La duración de bloqueos por tiempo se registra hasta la hora de finalización prevista.
- Las programaciones pasadas se rechazan. Si el teléfono estuvo apagado, una programación única se recupera al volver a encenderlo si lleva menos de 24 horas vencida; si ya expiró, queda anotada en el historial. Si coincide con otro bloqueo, queda registrada como no ejecutada.
- Las programaciones diarias respetan la fecha de inicio elegida.
- Las reflexiones tienen un máximo de 1.000 palabras y una salida de emergencia que deja constancia de la cancelación.
- La base de datos se mantiene en memoria durante la ejecución para evitar volver a leer y parsear el JSON en cada petición.
- La pantalla de bloqueo ya no mantiene el panel encendido continuamente durante bloqueos largos.
- `allowBackup=true` permite que Android incluya los datos de la app en sus mecanismos de copia/restauración compatibles.

## Firma de APK: importante

Se eliminó `app/debug.keystore` del repositorio. Las APK debug son solo para pruebas y no deben distribuirse como actualizaciones de producción.

Para generar APK de publicación, crea una clave privada de firma y configura estos **GitHub Actions Secrets**:

- `ANDROID_KEYSTORE_BASE64`: contenido del archivo `.jks` codificado en Base64.
- `ANDROID_KEYSTORE_PASSWORD`: contraseña del almacén.
- `ANDROID_KEY_ALIAS`: alias de la clave.
- `ANDROID_KEY_PASSWORD`: contraseña de la clave.

La clave debe guardarse fuera del repositorio y conservarse en un lugar seguro. Si se pierde, no podrás publicar actualizaciones que Android acepte como actualización de la instalación firmada con esa misma clave.

El flujo de GitHub Actions siempre genera un APK debug de prueba. Solo genera y publica una APK release cuando están configurados los secretos de firma.

**Importante:** la primera APK release firmada con una clave nueva no podrá instalarse encima de la versión debug anterior, porque Android exige que las firmas coincidan. Exporta tus datos desde Ajustes antes de cambiar de firma.

## Dónde está cada cosa

| Qué quieres cambiar | Archivo |
|---|---|
| Diseño de Inicio, Colección, Historial, Reflexiones y Ajustes | `app/src/main/assets/index.html` |
| Diseño de la pantalla de bloqueo | `app/src/main/assets/bloqueo.html` |
| Lógica, datos, historial y programaciones | `app/src/main/java/com/bloqueo/reflexion/Logica.java` |
| Recepción de alarmas y reinicio | `AlarmReceiver.java`, `BootReceiver.java`, `Planificador.java` |
| Puente entre Java y JavaScript | `Puente.java` |
| Firma de APK | `app/build.gradle` y secretos de GitHub Actions |
| Permisos y actividades | `app/src/main/AndroidManifest.xml` |

## Compilar

En GitHub, abre **Actions** y ejecuta el flujo. El artefacto `BloqueoReflexion-debug-prueba` es únicamente para probar. Para publicar una actualización instala únicamente la APK `release` firmada con la misma clave privada de las versiones anteriores.

## Nuevas funciones — Parte 1

Se añadieron estas primeras funciones del documento `Nuevas funcionalidades · Parte 1`:

- **Concentración:** temporizador de 15, 25, 45, 60, 90 o 120 minutos, propósito escrito, asociación opcional con un objetivo, registro de sesiones y opción de escribir una reflexión al finalizar. El temporizador conserva su hora de inicio y fin en el almacenamiento local del WebView, por lo que recalcula el tiempo al volver a la pantalla.
- **Objetivos:** creación con nombre, descripción, fecha objetivo y estado activo/pausado/completado. Se pueden cambiar de estado y eliminar.
- **Reflexiones:** editor con título opcional, pregunta guiada, categorías iniciales, etiquetas, favorito, contador de palabras y borrador local automático. Las entradas se pueden buscar por título/contenido.
- **Recuerdos:** vista de reflexiones con más de siete días de antigüedad.
- **Recordatorios:** se añadió categoría y campo opcional para asociar un ID de objetivo a una programación de notificación. Las categorías iniciales son disciplina, propósitos, lectura, concentración y motivación.
- **Datos:** el JSON incorpora colecciones `objetivos`, `concentraciones` y `categorias`; la importación sigue aceptando respaldos anteriores que no tengan esas colecciones.

### Limitaciones de esta primera implementación

- El temporizador de concentración todavía **no activa automáticamente el bloqueo de Android** durante la sesión. El temporizador se actualiza cuando la interfaz está activa y recalcula el tiempo al volver, pero no muestra por ahora una notificación del fin si la app queda en segundo plano.
- La imagen de Colección aún no se puede asociar a un objetivo desde su editor.
- El borrador de reflexión se guarda localmente en el WebView; el guardado definitivo en `data.json` ocurre al pulsar Guardar. No se ha implementado sincronización automática en servidor cada pocos segundos.
- Las categorías de reflexión iniciales están disponibles, pero la gestión completa de categorías personalizadas, filtros combinados y edición de entradas existentes queda pendiente.
- Los recordatorios conservan categoría e ID de objetivo, pero aún no tienen un editor completo de programación ni un selector visual de reflexión asociada.

### Validaciones realizadas

- Sintaxis de JavaScript comprobada con Node.js (`node --check`).
- XML de `AndroidManifest.xml` comprobado.
- La compilación Gradle/Android no se pudo ejecutar en este entorno porque no hay Gradle ni Android SDK instalados. Se debe compilar y probar en Android Studio o GitHub Actions antes de instalar en el teléfono.
