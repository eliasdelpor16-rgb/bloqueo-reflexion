#!/bin/bash
# Pruebas de la lógica en una JVM normal. Requiere JDK 11+ y una implementación de org.json
# (p. ej. en Ubuntu: apt install libandroid-json-org-java  →  /usr/share/java/json-android.jar)
set -e
AQUI="$(cd "$(dirname "$0")" && pwd)"
JSON="${JSON_JAR:-/usr/share/java/json-android.jar}"
SRC="$AQUI/../app/src/main/java/com/bloqueo/reflexion"
OUT="$(mktemp -d)"
javac -encoding UTF-8 -d "$OUT" -cp "$JSON" "$SRC/Logica.java" "$SRC/Esquema.java" "$SRC/Respaldo.java" "$SRC/Exportador.java" "$AQUI/java/com/bloqueo/reflexion/PruebasParte3.java"
java -cp "$OUT:$JSON" com.bloqueo.reflexion.PruebasParte3
