# Bloqueo con reflexión

## Cambios de seguridad y fiabilidad

- `data.json` se escribe mediante archivo temporal y `fsync`; se conserva `data.json.bak`.
- Si el JSON principal está dañado, la app intenta recuperar la copia. Si ambas copias están dañadas, no crea una base vacía ni sobrescribe los datos.
- En **Ajustes › Privacidad y datos** se crean y restauran copias de seguridad (ver «Parte 3»). Ya no existe el botón de exportar/importar JSON; los `.json` de las versiones anteriores se siguen pudiendo restaurar desde ahí.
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

**Importante:** la primera APK release firmada con una clave nueva no podrá instalarse encima de la versión debug anterior, porque Android exige que las firmas coincidan. Exporta una copia (.zip, con imágenes y videos) desde Ajustes › Privacidad y datos antes de cambiar de firma.

## Dónde está cada cosa

| Qué quieres cambiar | Archivo |
|---|---|
| Diseño de Inicio, Colección, Historial, Reflexiones y Ajustes | `app/src/main/assets/index.html` |
| Diseño de la pantalla de bloqueo | `app/src/main/assets/bloqueo.html` |
| Lógica, datos, historial y programaciones | `app/src/main/java/com/bloqueo/reflexion/Logica.java` |
| Estructura de los datos, versión del esquema y migraciones | `Esquema.java` |
| Copias de seguridad (.zip) | `Respaldo.java` |
| Exportar reflexiones (TXT y PDF) | `Exportador.java`, `PdfReflexiones.java` |
| Bloqueo de apps durante la concentración | `VigilanteService.java`, `AppBloqueadaActivity.java` |
| Miniaturas y foto de perfil | `Imagenes.java` |
| Pruebas automáticas | carpeta `pruebas/` |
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

### Qué hace ahora cada función

- **Concentración:** la sesión se guarda en `data.json` y una alarma del sistema avisa con una notificación al terminar, aunque cierres la app o el teléfono esté bloqueado. Opcionalmente puede bloquear el teléfono durante la sesión (reutiliza el bloqueo por tiempo: no se puede salir antes). Al terminar se ofrece escribir una reflexión ya vinculada al objetivo. Las sesiones aparecen en el Historial.
- **Objetivos:** se crean y editan en una hoja con nombre, descripción, fecha, estado e **imagen de tu colección**. Cada tarjeta muestra cuántas sesiones y cuánto tiempo llevas.
- **Reflexiones:** se pueden **editar** después de guardarlas, marcar como favoritas desde el detalle, filtrar por categoría y favoritas (combinables con la búsqueda por título, texto o etiqueta) y crear **categorías propias** (desde el editor o en Ajustes).
- **Borrador:** el editor guarda el borrador en el teléfono (`data.json`) unos segundos después de dejar de escribir, y también localmente al instante. Se recupera al volver a abrir el editor.
- **Recordatorios:** se pueden **editar** (botón Editar en Programados). Las notificaciones llevan la categoría como título y permiten elegir un objetivo y una reflexión asociada; al tocar la notificación se abre esa reflexión.

### Pendiente

- La compilación Gradle/Android no se pudo ejecutar en el entorno de desarrollo: compila y prueba en GitHub Actions o Android Studio antes de instalar.
- La alarma de fin de concentración usa el mismo mecanismo que los bloqueos programados (aparece el icono de alarma en la barra de estado).

### Validaciones realizadas

- Sintaxis de JavaScript comprobada con Node.js (`node --check`) y flujo de pantallas probado en un navegador con un puente simulado.
- `Logica.java` comprobada con `javac` contra un sustituto de `org.json` (solo verifica tipos y sintaxis).
- XML de `AndroidManifest.xml` comprobado.
- La compilación Gradle/Android no se pudo ejecutar en este entorno porque no hay Gradle ni Android SDK instalados. Se debe compilar y probar en Android Studio o GitHub Actions antes de instalar en el teléfono.

## Nuevas funciones — Parte 2

Funciones del documento `Nuevas funcionalidades · Parte 2`, tras la revisión y corrección de errores.

### Qué hace ahora cada función

- **Colección:** cada miniatura tiene un único botón ⋯ (o se toca la imagen) que abre una hoja para organizarla: categoría (las de siempre, «Sin categoría» o una propia con «Otra…»), colección, etiquetas y **reflexiones vinculadas elegidas de una lista** (sin teclear IDs). Quitar una imagen está dentro de esa hoja y pide un segundo toque, porque borra el archivo.
- **Imágenes y reflexiones:** el vínculo se puede crear desde los dos lados. Desde la imagen se eligen reflexiones de una lista; desde el detalle de una reflexión, «Vincular/Editar» abre una cuadrícula de imágenes donde se tocan las que se quieren relacionar.
- **Colecciones:** botón «Colecciones» para crear, renombrar y eliminar (no se repiten nombres). Al eliminar una colección sus imágenes y frases no se borran: quedan sin colección.
- **Frases y citas:** hoja para crear y **editar** (autor, fuente, categoría, colección, etiquetas). La lista respeta los filtros de categoría y colección. Máximo 500 caracteres.
- **Presentación del bloqueo:** ajuste propio («Presentación del bloqueo») con colección, intervalo, orden, frases y transiciones. **Los filtros de la galería ya no cambian lo que muestra el bloqueo.** Los ajustes antiguos (`cid`) se migran al filtro de la galería.
  - *Orden:* «Aleatorio» usa la mezcla que se hace al empezar el bloqueo y se conserva si la pantalla se reabre; «Secuencial» ordena por nombre de archivo.
  - Una sesión de concentración con bloqueo puede elegir su propia colección de imágenes; manda sobre la de Presentación.
  - Si la colección elegida ya no existe o no tiene imágenes, se muestran todas.
  - «Transiciones» desactivadas quita el fundido y también el zoom lento.
  - Ocultar frases en el bloqueo ya no oculta la biblioteca de frases en Colección.
  - **La frase cambia con cada imagen** (en orden de creación si el orden es secuencial, o desde un punto al azar si es aleatorio) y, si hay más imágenes que frases, la lista vuelve a empezar. El punto de partida se guarda por sesión, así que reabrir la pantalla no la reordena.
- **Historial:**
  - Selector **7 días / Este mes** con cuatro indicadores (sesiones completadas, minutos de concentración, reflexiones y días activos) y su **cambio frente al periodo anterior**: los 7 días previos, o el mismo tramo del mes anterior (para no comparar un mes a medias con uno completo). El cambio se muestra sin colores de «mejor/peor»: te comparas solo contigo.
  - **Gráfico de barras por día** con selector de métrica (minutos, sesiones o reflexiones). En 7 días cada barra lleva su valor; en el mes se muestran los días del 1 a hoy.
  - **Calendario en cuadrícula mensual** (lunes a domingo) con los días de actividad marcados, hoy resaltado y los futuros desactivados. Se navega por meses hasta el del primer registro. Tocar un día filtra la lista; tocarlo otra vez lo desmarca.
  - Las estadísticas cuentan **actividad real**: no cuentan notificaciones ni lo cancelado, omitido o fallido. Los minutos de concentración salen solo de las sesiones de concentración; el bloqueo que acompaña a una sesión se marca como «Bloqueo de concentración» y no se cuenta aparte.
  - El historial conserva los últimos **3000** registros (antes 300). La lista se muestra de 60 en 60 con «Mostrar más».
- **Etiquetas compartidas:** hay un único catálogo, formado por las etiquetas creadas a mano y todas las usadas en reflexiones, objetivos, sesiones, frases e imágenes (sin distinguir mayúsculas ni acentos). Todos los campos de etiquetas muestran las existentes para tocarlas. Al tocar una etiqueta (en Ajustes, en el detalle de una reflexión o en la lista) se abre una pantalla que reúne todo lo que la usa, y desde ahí se puede **renombrar** (si ya existe otra, se unen) o **eliminar** de todos los elementos.
- **Búsqueda global (Inicio):** busca sin distinguir mayúsculas ni acentos, también por `#etiqueta`, a partir de 2 letras y con pequeña espera para no consultar en cada pulsación. Las imágenes se encuentran por categoría, colección y etiquetas (no por nombre de archivo) y salen con miniatura. Del historial solo se buscan notificaciones y bloqueos; las sesiones y reflexiones ya salen como tal.
- **Datos:** al borrar una reflexión se quitan sus vínculos con imágenes. Al guardar, las etiquetas se normalizan (sin `#`, sin repetidas, máximo 12 por elemento y 32 caracteres cada una).

### Límites conocidos

- El gráfico es de barras sencillas, sin ejes ni escala numérica; el valor exacto se ve sobre cada barra en la vista de 7 días.
- La pantalla de bloqueo lee los ajustes (colección, orden, frases, transiciones) al empezar la sesión: un cambio se nota a partir del siguiente bloqueo.
- (Resuelto en la Parte 3: la copia .zip puede incluir imágenes y videos.)
- Con el tope de 3000 registros, las estadísticas de periodos muy antiguos pueden quedar incompletas.

### Cómo se comprobó

- `Logica.java` se compiló con `javac` y se probó con 47 pruebas automáticas sobre `/api/*` (colecciones, imágenes, frases, etiquetas, búsqueda, vínculos desde la reflexión, borrados en cascada, tope del historial y colección de sesión).
- `index.html` y `bloqueo.html` se ejecutaron en un DOM simulado (jsdom) conectado a esa misma lógica Java: 110 comprobaciones de interfaz (hojas, filtros, doble toque, etiquetas, búsqueda con espera, vincular desde la reflexión, indicadores y comparación con eventos de resultado conocido, gráfico, calendario y paginación) y 21 de la pantalla de bloqueo (colección, orden, estabilidad al reabrir, colección borrada o vacía, rotación de frases, transiciones).
- El aspecto se revisó con capturas en un Chromium sin cabeza a tamaño de móvil (390×844), en tema claro y oscuro, con imágenes y datos de ejemplo: Colección, hojas, Historial (7 días y mes), calendario, etiquetas, búsqueda y detalle de reflexión.
- **No se compiló con Gradle/Android ni se probó en un teléfono real**: no hay SDK en este entorno. Compila y prueba en Android Studio o GitHub Actions antes de instalar.

## Nuevas funciones — Parte 3

Funciones del documento `Nuevas funciones · Parte 3` (configuración, datos y robustez técnica). Todo se guarda solo en el teléfono.

### Qué hace ahora cada función

- **Perfil** (botón de persona en Inicio, y Ajustes › Perfil): nombre, foto opcional (se recorta a cuadrado y se reduce), descripción, seis estadísticas generales y acceso a tus objetivos. No requiere cuenta.
- **Apariencia** (Ajustes › Apariencia): tema automático/claro/oscuro, **color de acento** (5 colores; cada uno tiene un tono para claro y otro para oscuro, todos con más de 5:1 de contraste), **tamaño del texto** (Auto = el de Android, o fijo de 90 % a 140 %) y **animaciones** (Automático, Reducidas, Sin animaciones). Los componentes son los mismos en ambos temas.
- **Concentración** (Ajustes › Concentración): duraciones disponibles y predeterminada, bloqueo del teléfono por defecto, qué pasa al terminar (preguntar / abrir el editor / nada) y si avisa con notificación, **apps bloqueadas** y **horarios recurrentes** (sesiones que empiezan solas a una hora y en días concretos; los recordatorios normales también admiten días concretos).
- **Bloqueo de apps:** Android no deja que una app cierre a otra, así que funciona por vigilancia: durante la sesión un servicio mira cada segundo qué app está abierta y, si está en la lista, muestra encima una pantalla de aviso («Volver al inicio» / «Terminar la sesión»). Modo «solo las elegidas» o «todas menos excepciones» (siempre se permiten inicio, teléfono y sistema). Es opcional, está desactivado por defecto y **no es un candado**. Necesita «Acceso de uso» (sin él la sesión funciona, sin bloquear apps) y «Mostrar sobre otras apps» (sin él solo se envía una notificación).
- **Privacidad y datos** (Ajustes › Privacidad y datos): explica dónde se guardan los datos (carpeta privada de la app, sin servidores), cuánto ocupan y qué incluye cada cosa.
  - **Copias locales** (solo datos, sin imágenes ni videos) y **copia exportable .zip** (con imágenes y videos si se quiere). El archivo **no está cifrado**.
  - **Restaurar:** primero se valida el archivo (estructura, versión, suma SHA-256, integridad de cada archivo, rutas peligrosas) y se muestra qué se añadirá o reemplazará. *Combinar* añade lo que falta sin tocar lo existente y sin duplicar (por identificador; reflexiones y frases también por contenido; colecciones por nombre); *Reemplazar* sustituye los datos (las imágenes de este teléfono no se borran). Es todo o nada y antes se guarda una copia automática de tus datos actuales (se conservan las 5 últimas).
  - **Eliminar:** reflexiones, historial (+ sesiones) o todo. Piden confirmación; «todo» exige escribir BORRAR; se puede guardar antes una copia. Al borrar de verdad se eliminan también los restos (`data.json.bak`, copias de migración), y los títulos/vínculos de las reflexiones desaparecen del historial. No se puede borrar todo con un bloqueo activo.
- **Exportar reflexiones:** PDF o TXT, una (desde su detalle) o todas (Privacidad y datos), con fecha, título, categoría, objetivo y etiquetas. Se guardan donde elijas con el selector de archivos de Android.
- **Base de datos organizada:** `data.json` lleva un número de **esquema** (ahora 3). Al abrir datos antiguos se migran sin perder nada, guardando antes `data.json.pre-esquemaN`; se asignan identificadores únicos y se limpian vínculos rotos. Datos de una versión **más nueva** se rechazan sin tocarlos.
- **Persistencia de sesiones:** cada sesión lleva `id`, `estado`, inicio y duración. Se recupera tras cerrar/reiniciar (el restante se recalcula con marcas de tiempo), se cierra **una sola vez** aunque lleguen dos cierres a la vez, y si terminó con el teléfono apagado se cierra y se avisa tarde. Si el reloj se atrasa, el tiempo restante nunca supera la duración total. El aviso de «ofrecer reflexión» ya no depende de que la app estuviera abierta al terminar.
- **Notificaciones locales:** los recordatorios se pueden crear, editar y cancelar (como antes), ahora también se recalculan al cambiar la hora o la zona horaria, y al volver a abrir la app.
- **Bloqueo y permisos** (Ajustes › Bloqueo y permisos): avisa de que el bloqueo no es infalible, muestra el dispositivo y la versión de Android, cada permiso con **qué pasa si falta**, botones para probar una notificación y un bloqueo de 1 minuto, y consejos según el fabricante.
- **Rendimiento y accesibilidad:** miniaturas (320 px) que se generan en segundo plano para imágenes y videos, carga diferida, y fallback al original si aún no existe; las hojas son diálogos accesibles (foco, Escape); controles con nombre accesible; objetivos táctiles mayores; contraste revisado; el texto escala con el ajuste.

### Cambios de comportamiento a tener en cuenta

- Restaurar un respaldo **ya no reactiva** el bloqueo que traía (antes un `.json` con una sesión en curso volvía a bloquear el teléfono). Tampoco se restauran recordatorios de una sola vez que ya pasaron.
- Se quitó el botón de exportar/importar JSON de Ajustes; lo sustituye lo anterior.
- Si falla una operación, se descartan los cambios a medias en memoria y se vuelve a leer el disco.

### Lo que se dejó fuera a propósito (apartado 4 del documento)

Comunidad pública, clasificaciones, puntos y recompensas, IA que analice pensamientos, sincronización obligatoria en la nube y estadísticas en exceso.

### Cómo se comprobó (y qué NO)

- `pruebas/ejecutar.sh`: **157 comprobaciones** de la lógica en una JVM (migraciones desde datos antiguos, versión más nueva, configuración, horarios por días, sesiones tras reiniciar, doble cierre, reloj atrasado, respaldos corruptos/truncados/con rutas peligrosas/de otra app, restaurar dos veces sin duplicar, deshacer, borrado sin restos, exportación).
- `pruebas/ejecutar_ui.sh`: **150 comprobaciones** de la interfaz con Chromium (Playwright) conectado a la lógica real: todas las pantallas sin errores de JavaScript ni desbordes (también con texto ×1,4), cada ajuste, horarios, restauración, borrado con confirmación, miniaturas con fallback y accesibilidad. Revisado además con capturas (claro y oscuro).
- Las clases de Android (`MainActivity`, `Puente`, `VigilanteService`, `AppBloqueadaActivity`, `Imagenes`, `PdfReflexiones`, receptores) se compilaron contra el `android.jar` del nivel 23: sin errores de tipos ni de sintaxis; solo quedan las APIs posteriores (canales de notificación, `R`…), que existen con `compileSdk 34`.
- **No se ha ejecutado nada en un teléfono ni con Gradle.** Sin probar en un dispositivo real: la generación del PDF, las miniaturas de imágenes y videos, el selector de archivos, el servicio de vigilancia de apps (permiso de uso, aviso sobre otras apps, comportamiento por fabricante), las alarmas tras cambiar la hora y la foto de perfil. Sigue la lista de `PRUEBAS.md` antes de fiarte.
