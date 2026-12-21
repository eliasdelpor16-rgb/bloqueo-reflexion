package com.bloqueo.reflexion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Estructura de data.json: versión del esquema, migraciones entre versiones, configuración y
 * reparación de referencias. No depende de Android, así que se puede probar en una JVM normal.
 *
 * Modelo (todo en un único data.json, cada lista con identificadores estables):
 *   reflexiones, objetivos, concentraciones (sesiones), historial (eventos), frases, colecciones,
 *   imagenes (metadatos; la clave estable es el nombre del archivo), programas (recordatorios y horarios),
 *   categorias y etiquetas (catálogos), config, perfil.
 * Relaciones: imagenes.reflexionIds → reflexiones.id · imagenes/frases.coleccionId → colecciones.id ·
 *   reflexiones/concentraciones.objetivoId → objetivos.id · programas.reflexionId → reflexiones.id.
 */
final class Esquema {
    /** 0 = primeras versiones, 1 = Parte 1, 2 = Parte 2, 3 = Parte 3 (configuración, perfil, respaldos). */
    static final int VERSION = 3;

    static final String[] LISTAS = {"programas", "reflexiones", "historial", "objetivos", "concentraciones",
            "categorias", "colecciones", "frases", "etiquetas", "imagenes"};
    /** Listas de objetos con identificador estable "id". */
    static final String[] CON_ID = {"programas", "reflexiones", "historial", "objetivos", "concentraciones", "colecciones", "frases"};
    /** Listas cuyos elementos son objetos (categorias y etiquetas son listas de textos). */
    static final String[] DE_OBJETOS = {"programas", "reflexiones", "historial", "objetivos", "concentraciones", "colecciones", "frases", "imagenes"};

    static final List<String> ESTADOS_OBJETIVO = Arrays.asList("activo", "pausado", "completado");
    static final List<String> AL_FINALIZAR = Arrays.asList("preguntar", "editor", "nada");
    static final List<String> MODOS_APPS = Arrays.asList("elegidas", "todas");
    private static final Pattern PAQUETE = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$");

    private Esquema() {
    }

    /* ======================= datos vacíos y migración ======================= */

    /** Base de datos nueva, ya en la versión actual. */
    static JSONObject vacio() throws Exception {
        JSONObject d = new JSONObject();
        migrar(d);
        return d;
    }

    /**
     * Lleva {@code d} a la versión actual, de forma idempotente. Los pasos por versión son aditivos:
     * nunca eliminan información del usuario. Lanza IOException si los datos son de una versión más nueva.
     * Devuelve true si algo cambió.
     */
    static boolean migrar(JSONObject d) throws Exception {
        int v = Math.max(0, d.optInt("esquema", 0));
        if (v > VERSION) {
            throw new IOException("Estos datos fueron creados por una versión más nueva de la app (esquema " + v
                    + "; esta versión entiende hasta el " + VERSION + "). Actualiza la app para abrirlos.");
        }
        String antes = d.toString();
        for (String k : LISTAS) if (!(d.opt(k) instanceof JSONArray)) d.put(k, new JSONArray());
        for (String k : DE_OBJETOS) soloObjetos(d, k);
        soloTextos(d, "categorias");
        soloTextos(d, "etiquetas");
        for (String k : new String[]{"foco", "sesion", "borrador", "finPendiente"})
            if (d.has(k) && !(d.opt(k) instanceof JSONObject)) d.remove(k);

        // Pasos por versión. Hoy todos son aditivos y los cubre normalizar(); aquí se añadirían, en orden,
        // los futuros `if (v < 4) {...}` que no sean idempotentes.
        // v0 → v1: campos de reflexiones y recordatorios. v1 → v2: imágenes, colecciones, frases, etiquetas.
        // v2 → v3: configuración, perfil, identificadores únicos y referencias válidas.
        normalizar(d);
        reparar(d);
        if (d.optInt("esquema", -1) != VERSION) d.put("esquema", VERSION);
        return !antes.equals(d.toString());
    }

    private static void soloObjetos(JSONObject d, String clave) throws Exception {
        JSONArray a = d.getJSONArray(clave);
        boolean limpio = true;
        for (int i = 0; i < a.length() && limpio; i++) limpio = a.opt(i) instanceof JSONObject;
        if (limpio) return;
        JSONArray n = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (a.opt(i) instanceof JSONObject) n.put(a.opt(i));
        d.put(clave, n);
    }

    private static void soloTextos(JSONObject d, String clave) throws Exception {
        JSONArray a = d.getJSONArray(clave), n = new JSONArray();
        Set<String> vistos = new HashSet<String>();
        boolean cambio = false;
        for (int i = 0; i < a.length(); i++) {
            Object o = a.opt(i);
            String t = o instanceof String ? ((String) o).trim() : "";
            if (t.isEmpty() || !vistos.add(Logica.norm(t))) { cambio = true; continue; }
            n.put(t);
        }
        if (cambio) d.put(clave, n);
    }

    /** Rellena los campos que faltan con valores por defecto (sin tocar los existentes). */
    private static void normalizar(JSONObject d) throws Exception {
        JSONArray rs = d.getJSONArray("reflexiones");
        for (int i = 0; i < rs.length(); i++) {
            JSONObject x = rs.getJSONObject(i);
            String texto = x.optString("texto", "");
            if (!x.has("texto")) x.put("texto", texto);
            if (!x.has("ts") || x.optLong("ts") <= 0) x.put("ts", x.optLong("id", 0));
            if (!x.has("titulo")) x.put("titulo", "");
            if (!x.has("categoria") || x.optString("categoria").trim().isEmpty()) x.put("categoria", "Personal");
            if (!(x.opt("etiquetas") instanceof JSONArray)) x.put("etiquetas", new JSONArray());
            if (!x.has("favorita")) x.put("favorita", false);
            if (!x.has("objetivoId")) x.put("objetivoId", 0);
            if (!x.has("palabras")) x.put("palabras", Logica.contar(texto));
        }
        JSONArray ps = d.getJSONArray("programas");
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.getJSONObject(i);
            if (!p.has("modo")) p.put("modo", "reflexion");
            if (!p.has("categoria")) p.put("categoria", "propósitos");
            if (!p.has("objetivoId")) p.put("objetivoId", 0);
            if (!p.has("reflexionId")) p.put("reflexionId", 0);
            if (p.has("dias")) p.put("dias", dias(p.optJSONArray("dias")));
        }
        JSONArray os = d.getJSONArray("objetivos");
        for (int i = 0; i < os.length(); i++) {
            JSONObject o = os.getJSONObject(i);
            if (!ESTADOS_OBJETIVO.contains(o.optString("estado"))) o.put("estado", "activo");
            if (!(o.opt("etiquetas") instanceof JSONArray)) o.put("etiquetas", new JSONArray());
            if (!o.has("descripcion")) o.put("descripcion", "");
        }
        JSONArray cs = d.getJSONArray("concentraciones");
        for (int i = 0; i < cs.length(); i++) {
            JSONObject c = cs.getJSONObject(i);
            if (!(c.opt("etiquetas") instanceof JSONArray)) c.put("etiquetas", new JSONArray());
        }
        JSONArray fs = d.getJSONArray("frases");
        for (int i = 0; i < fs.length(); i++) {
            JSONObject f = fs.getJSONObject(i);
            if (!(f.opt("etiquetas") instanceof JSONArray)) f.put("etiquetas", new JSONArray());
            if (!f.has("coleccionId")) f.put("coleccionId", 0);
            if (!f.has("categoria")) f.put("categoria", "Personal");
        }
        JSONArray is = d.getJSONArray("imagenes"), validas = new JSONArray();
        Set<String> archivos = new HashSet<String>();
        for (int i = 0; i < is.length(); i++) {
            JSONObject im = is.getJSONObject(i);
            String a = im.optString("archivo", "");
            if (a.isEmpty() || a.indexOf('/') >= 0 || a.indexOf('\\') >= 0 || !archivos.add(a)) continue;
            if (!im.has("categoria") || im.optString("categoria").trim().isEmpty()) im.put("categoria", "Personal");
            if (!im.has("coleccionId")) im.put("coleccionId", 0);
            if (!(im.opt("etiquetas") instanceof JSONArray)) im.put("etiquetas", new JSONArray());
            if (!(im.opt("reflexionIds") instanceof JSONArray)) im.put("reflexionIds", new JSONArray());
            validas.put(im);
        }
        if (validas.length() != is.length()) d.put("imagenes", validas);

        d.put("config", validarConfig(d.optJSONObject("config"), null));
        JSONObject perfil = d.optJSONObject("perfil");
        if (perfil == null) perfil = new JSONObject();
        d.put("perfil", new JSONObject()
                .put("nombre", Logica.recortarTexto(perfil.optString("nombre", ""), 40))
                .put("descripcion", Logica.recortarTexto(perfil.optString("descripcion", ""), 300))
                .put("foto", seguroNombre(perfil.optString("foto", "")))
                .put("creado", perfil.optLong("creado", 0)));
    }

    /** Identificadores únicos y referencias válidas (idempotente). */
    private static void reparar(JSONObject d) throws Exception {
        for (String k : CON_ID) {
            JSONArray a = d.getJSONArray(k);
            long max = 0;
            for (int i = 0; i < a.length(); i++) max = Math.max(max, a.getJSONObject(i).optLong("id", 0));
            long siguiente = Math.max(max, System.currentTimeMillis()) + 1;
            Set<Long> vistos = new HashSet<Long>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.getJSONObject(i);
                long id = x.optLong("id", 0);
                if (id <= 0 || !vistos.add(id)) {
                    id = siguiente++;
                    x.put("id", id);
                    vistos.add(id);
                }
            }
        }
        Set<Long> reflexiones = ids(d.getJSONArray("reflexiones"));
        Set<Long> colecciones = ids(d.getJSONArray("colecciones"));
        JSONArray is = d.getJSONArray("imagenes");
        for (int i = 0; i < is.length(); i++) {
            JSONObject im = is.getJSONObject(i);
            if (im.optLong("coleccionId") != 0 && !colecciones.contains(im.optLong("coleccionId"))) im.put("coleccionId", 0);
            JSONArray rid = im.getJSONArray("reflexionIds"), buenos = new JSONArray();
            Set<Long> vistos = new HashSet<Long>();
            for (int j = 0; j < rid.length(); j++) {
                long r = rid.optLong(j);
                if (reflexiones.contains(r) && vistos.add(r)) buenos.put(r);
            }
            if (buenos.length() != rid.length()) im.put("reflexionIds", buenos);
        }
        JSONArray fs = d.getJSONArray("frases");
        for (int i = 0; i < fs.length(); i++) {
            JSONObject f = fs.getJSONObject(i);
            if (f.optLong("coleccionId") != 0 && !colecciones.contains(f.optLong("coleccionId"))) f.put("coleccionId", 0);
        }
        JSONArray ps = d.getJSONArray("programas");
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.getJSONObject(i);
            if (p.optLong("reflexionId") != 0 && !reflexiones.contains(p.optLong("reflexionId"))) p.put("reflexionId", 0);
        }
    }

    static Set<Long> ids(JSONArray a) {
        Set<Long> r = new HashSet<Long>();
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null) r.add(x.optLong("id"));
        }
        return r;
    }

    /** Un nombre de archivo sin rutas; vacío si no es válido. */
    static String seguroNombre(String n) {
        if (n == null || n.isEmpty() || n.length() > 200 || n.indexOf('/') >= 0 || n.indexOf('\\') >= 0 || n.contains("..")) return "";
        return n;
    }

    /** Días de la semana válidos (1 = lunes … 7 = domingo), sin repetir y ordenados. */
    static JSONArray dias(JSONArray entrada) throws Exception {
        boolean[] marca = new boolean[8];
        for (int i = 0; entrada != null && i < entrada.length(); i++) {
            int v = entrada.optInt(i, 0);
            if (v >= 1 && v <= 7) marca[v] = true;
        }
        JSONArray r = new JSONArray();
        for (int v = 1; v <= 7; v++) if (marca[v]) r.put(v);
        return r;
    }

    /* ======================= configuración ======================= */

    /**
     * Combina {@code base} con los {@code cambios} (ambos opcionales) y devuelve una configuración válida
     * y completa: valores fuera de rango se corrigen, nunca se rechaza todo el conjunto.
     */
    static JSONObject validarConfig(JSONObject base, JSONObject cambios) throws Exception {
        JSONObject cBase = base == null ? null : base.optJSONObject("concentracion");
        JSONObject cNueva = cambios == null ? null : cambios.optJSONObject("concentracion");
        JSONObject f = new JSONObject();

        int def = entero(pick(cNueva, cBase, "duracionPredeterminada"), 25, 1, 720);
        JSONArray lista = duraciones(pick(cNueva, cBase, "duraciones"));
        f.put("duraciones", lista);
        boolean estaEnLista = false;
        for (int i = 0; i < lista.length(); i++) estaEnLista |= lista.optInt(i) == def;
        f.put("duracionPredeterminada", estaEnLista ? def : lista.optInt(0, 25));
        f.put("bloquearPorDefecto", booleano(pick(cNueva, cBase, "bloquearPorDefecto"), false));
        String fin = String.valueOf(pick(cNueva, cBase, "alFinalizar"));
        f.put("alFinalizar", AL_FINALIZAR.contains(fin) ? fin : "preguntar");
        f.put("avisoFinal", booleano(pick(cNueva, cBase, "avisoFinal"), true));

        JSONObject aBase = cBase == null ? null : cBase.optJSONObject("bloqueoApps");
        JSONObject aNueva = cNueva == null ? null : cNueva.optJSONObject("bloqueoApps");
        JSONObject apps = new JSONObject();
        apps.put("activo", booleano(pick(aNueva, aBase, "activo"), false));
        String modo = String.valueOf(pick(aNueva, aBase, "modo"));
        apps.put("modo", MODOS_APPS.contains(modo) ? modo : "elegidas");
        apps.put("elegidas", paquetes(pick(aNueva, aBase, "elegidas")));
        apps.put("permitidas", paquetes(pick(aNueva, aBase, "permitidas")));
        f.put("bloqueoApps", apps);
        return new JSONObject().put("concentracion", f);
    }

    private static Object pick(JSONObject nueva, JSONObject base, String clave) {
        if (nueva != null && nueva.has(clave)) return nueva.opt(clave);
        return base == null ? null : base.opt(clave);
    }

    private static int entero(Object o, int def, int min, int max) {
        int v = def;
        if (o instanceof Number) v = ((Number) o).intValue();
        else if (o instanceof String) {
            try { v = Integer.parseInt(((String) o).trim()); } catch (NumberFormatException e) { v = def; }
        }
        return Math.max(min, Math.min(max, v));
    }

    private static boolean booleano(Object o, boolean def) {
        if (o instanceof Boolean) return (Boolean) o;
        return def;
    }

    private static JSONArray duraciones(Object o) throws Exception {
        java.util.TreeSet<Integer> orden = new java.util.TreeSet<Integer>();
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length() && orden.size() < 8; i++) {
                int v = a.optInt(i, 0);
                if (v >= 1 && v <= 720) orden.add(v);
            }
        }
        if (orden.isEmpty()) orden.addAll(Arrays.asList(15, 25, 45, 60, 90, 120));
        JSONArray r = new JSONArray();
        for (int v : orden) r.put(v);
        return r;
    }

    private static JSONArray paquetes(Object o) throws Exception {
        JSONArray r = new JSONArray();
        Set<String> vistos = new HashSet<String>();
        if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length() && r.length() < 300; i++) {
                String p = a.optString(i, "").trim();
                if (p.length() <= 200 && PAQUETE.matcher(p).matches() && vistos.add(p)) r.put(p);
            }
        }
        return r;
    }

    /** Cuenta de elementos de cada lista (para informes y vistas previas). */
    static Map<String, Integer> conteos(JSONObject d) {
        Map<String, Integer> m = new HashMap<String, Integer>();
        for (String k : LISTAS) {
            JSONArray a = d.optJSONArray(k);
            m.put(k, a == null ? 0 : a.length());
        }
        return m;
    }
}
