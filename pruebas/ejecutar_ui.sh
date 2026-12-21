#!/bin/bash
# Prueba la interfaz con Chromium (Playwright) contra la Logica real. Requisitos: JDK 11+, org.json, Python con playwright.
set -e
AQUI="$(cd "$(dirname "$0")" && pwd)"
export JSON_JAR="${JSON_JAR:-/usr/share/java/json-android.jar}"
SRC="$AQUI/../app/src/main/java/com/bloqueo/reflexion"
export CLASES="$(mktemp -d)"
javac -encoding UTF-8 -d "$CLASES" -cp "$JSON_JAR" "$SRC/Logica.java" "$SRC/Esquema.java" "$SRC/Respaldo.java" "$SRC/Exportador.java" "$AQUI/java/com/bloqueo/reflexion/ServidorPrueba.java" 2>&1 | grep -v "^Note" || true
python3 "$AQUI/ui/probar_ui.py"
