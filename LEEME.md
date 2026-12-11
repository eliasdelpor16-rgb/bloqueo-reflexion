# Bloqueo con reflexión (app Android)

## Dónde está cada cosa

| Qué quieres cambiar | Archivo |
|---|---|
| Diseño de Inicio, Colección, Historial, Reflexiones y Ajustes | `app/src/main/assets/index.html` |
| Diseño de la pantalla de bloqueo | `app/src/main/assets/bloqueo.html` |
| Letra (Inter) | `app/src/main/assets/fonts/` y las líneas `@font-face` al inicio de cada página |
| Colores del tema claro y oscuro | las variables al inicio del `<style>` (`:root` para claro, `:root[data-tema=oscuro]` para oscuro) |
| Nombre de la app | `app/src/main/AndroidManifest.xml` (`android:label`) |
| Icono | `app/src/main/res/drawable/ic_launcher_background.xml` (degradado) y `ic_launcher_foreground.xml` (luna) |
| Cómo funcionan los bloqueos, el historial, etc. | `app/src/main/java/com/bloqueo/reflexion/Logica.java` |

## Cómo sacar una versión nueva

1. Cambia el archivo (en GitHub: abre el archivo, toca el lápiz, cambia, "Commit changes").
2. GitHub compila solo (pestaña **Actions**, tarda unos 4 minutos).
3. En **Releases** aparece una versión nueva con `BloqueoReflexion.apk`.
4. Descárgala e instálala encima de la anterior: tus reflexiones, imágenes y programaciones se conservan.

Importante: no borres ni cambies `app/debug.keystore`. Es la firma que permite instalar las
versiones nuevas encima de las viejas sin perder datos.

## Si la compilación falla

Abre la ejecución con la X roja en **Actions**, entra en el paso que falló y copia las últimas líneas del error.
