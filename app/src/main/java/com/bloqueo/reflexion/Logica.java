package com.bloqueo.reflexion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Toda la lógica de la app: guarda y lee los datos, decide cuándo empieza un bloqueo,
 * registra el historial y las reflexiones. No depende de Android, solo de la carpeta
 * donde guardar los archivos y de la interfaz Salida para avisar de lo que sí es del sistema.
 */
public class Logica {

    /** Lo que la lógica necesita pedirle al sistema Android. */
    public interface Salida {
        void lanzarBloqueo();
        boolean notificar(String mensaje);
        boolean aviso(String titulo, String mensaje, String ruta);
        void reprogramar();
        /** Pone en marcha o detiene la vigilancia de apps durante una sesión de concentración. */
        void vigilar();
    }

    static final Pattern MEDIA = Pattern.compile(
            ".*\\.(jpe?g|png|gif|webp|avif|bmp|mp4|webm|mkv|mov|3gp|m4v)$", Pattern.CASE_INSENSITIVE);

    private final File raiz;
    private final File media;
    private final File db;
    private final Salida salida;
    private int contador = 0;
    private JSONObject cache;

    /** Identificador reservado de la alarma que avisa del final de una sesión de concentración. */
    static final long FOCO_ID = 7L;

    public Logica(File dir, Salida salida) {
        this.raiz = dir;
        this.media = new File(dir, "media");
        this.db = new File(dir, "data.json");
        this.salida = salida;
        media.mkdirs();
    }

    public File carpetaMedia() {
        return media;
    }

    /* ---------- utilidades ---------- */

    static String fecha(Calendar c) {
        return String.format(Locale.US, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    static String hoy() {
        return fecha(Calendar.getInstance());
    }

    static int minutos(String hhmm) {
        String[] p = hhmm.split(":");
        return Integer.parseInt(p[0].trim()) * 60 + Integer.parseInt(p[1].trim());
    }

    static int contar(String t) {
        String valor = t == null ? "" : t.replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$", "");
        return valor.isEmpty() ? 0 : valor.split("[\\s\\p{Z}]+").length;
    }

    /** Recorta sin espacios sobrantes ni puntos suspensivos (para campos guardados). */
    static String recortarTexto(String s, int max) {
        String t = s == null ? "" : s.trim();
        return t.length() > max ? t.substring(0, max).trim() : t;
    }

    /** Texto apto para nombres de archivo: sin acentos, minúsculas y guiones. */
    static String slug(String s) {
        String t = norm(s).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (t.length() > 40) t = t.substring(0, 40).replaceAll("-+$", "");
        return t.isEmpty() ? "sin-titulo" : t;
    }

    static String extension(String mime) {
        if (mime == null) return null;
        switch (mime) {
            case "image/jpeg": return ".jpg";
            case "image/png": return ".png";
            case "image/webp": return ".webp";
            case "image/gif": return ".gif";
            case "image/avif": return ".avif";
            case "video/mp4": return ".mp4";
            case "video/webm": return ".webm";
            case "video/quicktime": return ".mov";
            case "video/3gpp": return ".3gp";
            case "video/x-matroska": return ".mkv";
            default: return null;
        }
    }

    /** Nombre seguro para guardar un archivo; si no trae extensión se la pone según su tipo. */
    public static String nombreArchivo(String original, String mime) {
        String n = (original == null ? "archivo" : original).replaceAll("[^\\w.\\-]", "_");
        if (!MEDIA.matcher(n).matches()) {
            String ext = extension(mime);
            if (ext != null) n += ext;
        }
        return n;
    }

    public synchronized String nuevoNombre(String original, String mime) {
        return System.currentTimeMillis() + "-" + (contador++) + "-" + nombreArchivo(original, mime);
    }

    private static String leer(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return new String(o.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }

    private static void escribir(File f, String s) throws IOException {
        File t = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) {
            o.write(s.getBytes(StandardCharsets.UTF_8));
            o.flush(); o.getFD().sync();
        }
        File bak = new File(f.getPath() + ".bak");
        if (f.exists()) {
            File copia = new File(bak.getPath() + ".tmp");
            try (FileInputStream in = new FileInputStream(f); FileOutputStream out = new FileOutputStream(copia)) {
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.flush(); out.getFD().sync();
            }
            if (bak.exists()) bak.delete();
            if (!copia.renameTo(bak)) throw new IOException("No se pudo guardar la copia de seguridad");
        }
        if (f.exists() && !f.delete()) throw new IOException("No se pudo reemplazar el archivo de datos");
        if (!t.renameTo(f)) throw new IOException("No se pudo confirmar el guardado");
    }

    /* ---------- datos ---------- */

    private synchronized JSONObject cargar() throws Exception {
        if (cache != null) return cache;
        JSONObject d = new JSONObject();
        final boolean existia = db.exists();
        File copiaSeguridad = new File(db.getPath() + ".bak");
        if (!db.exists() && copiaSeguridad.exists()) {
            d = new JSONObject(leer(copiaSeguridad));
        } else if (db.exists()) {
            try { d = new JSONObject(leer(db)); }
            catch (Exception e) {
                File bak = new File(db.getPath() + ".bak");
                if (!bak.exists()) throw new IOException("Los datos están dañados. No se sobrescribirán; intenta restaurar data.json.bak.", e);
                try {
                    d = new JSONObject(leer(bak));
                    File restaurado = new File(db.getPath() + ".restore");
                    try (FileOutputStream out = new FileOutputStream(restaurado)) {
                        out.write(d.toString().getBytes(StandardCharsets.UTF_8));
                        out.flush(); out.getFD().sync();
                    }
                    if (db.exists()) db.delete();
                    if (!restaurado.renameTo(db)) throw new IOException("No se pudo restaurar data.json");
                } catch (Exception x) { throw new IOException("data.json y su copia de seguridad están dañados. No se sobrescribirán.", x); }
            }
        }
        // Esquema versionado: si los datos son de una versión anterior se migran (nunca se pierde nada) y antes
        // se conserva una copia del archivo original. Si son de una versión más nueva, se lanza un error y no se toca nada.
        int versionAntes = Math.max(0, d.optInt("esquema", 0));
        boolean cambio = Esquema.migrar(d);
        if (cambio && existia) {
            if (versionAntes < Esquema.VERSION) {
                File pre = new File(raiz, "data.json.pre-esquema" + versionAntes);
                if (!pre.exists()) copiarArchivo(db.exists() ? db : copiaSeguridad, pre);
            }
            guardar(d);
        }
        cache = d;
        return d;
    }

    private static void copiarArchivo(File origen, File destino) throws IOException {
        File tmp = new File(destino.getPath() + ".tmp");
        try (FileInputStream in = new FileInputStream(origen); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.getFD().sync();
        }
        if (destino.exists()) destino.delete();
        if (!tmp.renameTo(destino)) throw new IOException("No se pudo copiar " + origen.getName());
    }

    private synchronized void guardar(JSONObject d) throws Exception {
        try {
            escribir(db, d.toString());
            cache = d;
        } catch (Exception e) {
            cache = null;
            throw e;
        }
    }

    /** Copia de los datos para un respaldo: sin la sesión de bloqueo en curso, que no tiene sentido restaurar. */
    public synchronized JSONObject datosParaRespaldo() throws Exception {
        JSONObject c = new JSONObject(cargar().toString());
        c.remove("sesion");
        c.remove("foco");
        c.remove("finPendiente");
        return c;
    }

    private static void insertar(JSONObject d, String clave, JSONObject item, int max) throws Exception {
        JSONArray viejo = d.getJSONArray(clave);
        JSONArray nuevo = new JSONArray();
        nuevo.put(item);
        for (int i = 0; i < viejo.length() && nuevo.length() < max; i++) nuevo.put(viejo.get(i));
        d.put(clave, nuevo);
    }

    private void registrar(JSONObject d, String tipo, long inicio, long fin, String estado, JSONObject detalle) throws Exception {
        JSONObject e = new JSONObject();
        e.put("id", System.currentTimeMillis() * 1000 + new Random().nextInt(1000));
        e.put("tipo", tipo);
        e.put("inicio", inicio);
        e.put("fin", fin);
        e.put("estado", estado);
        e.put("detalle", detalle);
        insertar(d, "historial", e, MAX_HISTORIAL);
    }


    private void guardarConcentracion(JSONObject d, long objetivoId, String objetivo, int duracion,
                                      long inicio, long fin, String estado, String nota) throws Exception {
        guardarConcentracion(d, objetivoId, objetivo, duracion, inicio, fin, estado, nota, 0, null);
    }

    private void guardarConcentracion(JSONObject d, long objetivoId, String objetivo, int duracion,
                                      long inicio, long fin, String estado, String nota,
                                      long sesionId, JSONArray etiquetas) throws Exception {
        JSONObject x = new JSONObject();
        x.put("id", System.currentTimeMillis());
        x.put("objetivoId", objetivoId);
        x.put("objetivo", objetivo);
        x.put("duracion", Math.max(1, Math.min(720, duracion)));
        x.put("inicio", inicio);
        x.put("fin", fin);
        x.put("nota", nota);
        x.put("estado", estado);
        if (sesionId > 0) x.put("sesionId", sesionId);
        x.put("etiquetas", etiquetas == null ? new JSONArray() : etiquetas);
        insertar(d, "concentraciones", x, 2000);
        registrar(d, "concentracion", inicio, fin, estado, new JSONObject()
                .put("objetivo", objetivo).put("duracion", x.optInt("duracion")).put("objetivoId", objetivoId)
                .put("sesionId", sesionId));
    }

    /** ¿Ya se anotó esta sesión? Evita contarla dos veces si el cierre llega por dos caminos. */
    private static boolean yaRegistrada(JSONObject d, long sesionId) {
        if (sesionId <= 0) return false;
        JSONArray a = d.optJSONArray("concentraciones");
        for (int i = 0; a != null && i < a.length() && i < 300; i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optLong("sesionId") == sesionId) return true;
        }
        return false;
    }

    /** Cierra la sesión de concentración en curso (si la hay) y la anota una sola vez en el historial. */
    private void cerrarFoco(JSONObject d, String estado, long fin) throws Exception {
        JSONObject f = d.optJSONObject("foco");
        if (f == null) return;
        d.remove("foco"); // primero se retira: así no puede cerrarse dos veces
        long sesionId = f.optLong("id", 0);
        if (yaRegistrada(d, sesionId)) return;
        long inicio = f.optLong("inicio");
        long cierre = Math.max(inicio, Math.min(fin, f.optLong("fin", fin)));
        guardarConcentracion(d, f.optLong("objetivoId", 0), f.optString("objetivo", ""),
                f.optInt("duracion", 25), inicio, cierre, estado, "", sesionId, f.optJSONArray("etiquetas"));
        if ("completada".equals(estado)) {
            d.put("finPendiente", new JSONObject().put("objetivo", f.optString("objetivo", ""))
                    .put("objetivoId", f.optLong("objetivoId", 0)).put("fin", cierre).put("sesionId", sesionId));
        }
    }

    /** Configuración de concentración vigente. */
    private static JSONObject cfgFoco(JSONObject d) {
        JSONObject c = d.optJSONObject("config");
        JSONObject f = c == null ? null : c.optJSONObject("concentracion");
        return f == null ? new JSONObject() : f;
    }

    /** Inicia una sesión de concentración (desde la pantalla o desde un horario recurrente). */
    public synchronized JSONObject iniciarFoco(JSONObject b) throws Exception {
        JSONObject d = cargar();
        if (vencer(d)) guardar(d);
        JSONObject viejo = d.optJSONObject("foco");
        if (viejo != null && viejo.optLong("fin") <= System.currentTimeMillis()) {
            cerrarFoco(d, "completada", viejo.optLong("fin"));
            guardar(d);
        }
        if (d.optJSONObject("foco") != null) return error("Ya hay una sesión de concentración en curso.");
        String objetivo = b.optString("objetivo", "").trim();
        if (objetivo.isEmpty()) return error("Escribe el propósito de la sesión.");
        int duracion = Math.max(1, Math.min(720, b.optInt("duracion", 25)));
        boolean bloquear = b.optBoolean("bloquear");
        if (bloquear) {
            JSONObject r = iniciar(new JSONObject().put("modo", "tiempo").put("minutos", duracion)
                    .put("coleccionId", b.optLong("coleccionId", 0)).put("foco", true));
            if (!r.optBoolean("ok")) return r;
            d = cargar();
        }
        long ahora = System.currentTimeMillis();
        JSONObject f = new JSONObject();
        f.put("id", ahora);
        f.put("estado", "en_curso");
        f.put("origen", b.optString("origen", "manual"));
        f.put("inicio", ahora);
        f.put("fin", ahora + duracion * 60000L);
        f.put("duracion", duracion);
        f.put("objetivo", recortarTexto(objetivo, 120));
        f.put("objetivoId", b.optLong("objetivoId", 0));
        f.put("bloquear", bloquear);
        f.put("etiquetas", limpiarEtiquetas(b.optJSONArray("etiquetas")));
        d.put("foco", f);
        guardar(d);
        salida.reprogramar();
        salida.vigilar();
        return ok();
    }

    /** Datos para el vigilante de apps, o null si no hay sesión de concentración con bloqueo de apps. */
    public synchronized JSONObject vigilancia() {
        try {
            JSONObject d = cargar();
            JSONObject f = d.optJSONObject("foco");
            if (f == null || f.optLong("fin") <= System.currentTimeMillis()) return null;
            JSONObject apps = cfgFoco(d).optJSONObject("bloqueoApps");
            if (apps == null || !apps.optBoolean("activo")) return null;
            return new JSONObject().put("fin", f.optLong("fin")).put("objetivo", f.optString("objetivo"))
                    .put("modo", apps.optString("modo", "elegidas"))
                    .put("elegidas", apps.optJSONArray("elegidas")).put("permitidas", apps.optJSONArray("permitidas"));
        } catch (Exception e) {
            return null;
        }
    }

    private static JSONArray sin(JSONArray a, String id) throws Exception {
        JSONArray r = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            if (!String.valueOf(o.optLong("id")).equals(id)) r.put(o);
        }
        return r;
    }

    public List<String> listarMedia() {
        List<String> r = new ArrayList<String>();
        File[] fs = media.listFiles();
        if (fs == null) return r;
        for (File f : fs) {
            if (f.isFile() && MEDIA.matcher(f.getName()).matches()) r.add(f.getName());
        }
        Collections.sort(r);
        return r;
    }

    /* ---------- sesiones de bloqueo ---------- */

    private static final long TOLERANCIA_RELOJ = 120000L;

    /**
     * Valida los tiempos de las sesiones guardadas. Si el reloj del teléfono se atrasó (o los datos son incoherentes),
     * el tiempo restante nunca puede superar la duración total: así un cambio de hora no deja a nadie bloqueado de más.
     */
    private boolean repararSesiones(JSONObject d) throws Exception {
        long ahora = System.currentTimeMillis();
        boolean cambio = false;
        JSONObject s = d.optJSONObject("sesion");
        if (s != null && "tiempo".equals(s.optString("tipo"))) {
            long inicio = s.optLong("inicio"), fin = s.optLong("fin");
            long dur = Math.max(60000L, Math.min(12L * 3600000L, fin - inicio));
            if (fin - ahora > dur + TOLERANCIA_RELOJ) {
                s.put("inicio", ahora);
                s.put("fin", ahora + dur);
                s.put("relojAjustado", true);
                cambio = true;
            }
        }
        JSONObject f = d.optJSONObject("foco");
        if (f != null) {
            long dur = Math.max(1, Math.min(720, f.optInt("duracion", 25))) * 60000L;
            long inicio = f.optLong("inicio"), fin = f.optLong("fin");
            if (f.optInt("duracion", 25) != dur / 60000L) { f.put("duracion", dur / 60000L); cambio = true; }
            if (inicio <= 0 || fin != inicio + dur) {
                if (inicio <= 0) inicio = fin > 0 ? fin - dur : ahora;
                f.put("inicio", inicio);
                f.put("fin", inicio + dur);
                fin = inicio + dur;
                cambio = true;
            }
            if (fin - ahora > dur + TOLERANCIA_RELOJ) { // el reloj se atrasó
                f.put("inicio", ahora);
                f.put("fin", ahora + dur);
                f.put("relojAjustado", true);
                cambio = true;
            }
            if (!f.has("id")) { f.put("id", inicio > 0 ? inicio : ahora); cambio = true; }
            if (!f.has("estado")) { f.put("estado", "en_curso"); cambio = true; }
        }
        return cambio;
    }

    /** Si un bloqueo por tiempo ya terminó, lo cierra. Devuelve true si cambió algo. */
    private boolean vencer(JSONObject d) throws Exception {
        boolean cambio = repararSesiones(d);
        JSONObject s = d.optJSONObject("sesion");
        if (s != null && "tiempo".equals(s.optString("tipo")) && System.currentTimeMillis() >= s.optLong("fin")) {
            terminar(d, "completado");
            return true;
        }
        return cambio;
    }

    private void terminar(JSONObject d, String estado) throws Exception {
        JSONObject s = d.optJSONObject("sesion");
        if (s == null) return;
        JSONObject det = new JSONObject();
        if ("tiempo".equals(s.optString("tipo"))) {
            det.put("etiqueta", s.optString("etiqueta"));
            if (s.optBoolean("foco")) det.put("foco", true);
        } else det.put("palabras", s.optInt("palabras"));
        long fin = System.currentTimeMillis();
        if ("tiempo".equals(s.optString("tipo"))) fin = Math.min(fin, s.optLong("fin", fin));
        registrar(d, s.optString("tipo", "reflexion"), s.optLong("inicio"), Math.max(s.optLong("inicio"), fin), estado, det);
        d.remove("sesion");
    }

    public synchronized boolean bloqueoActivo() {
        try {
            JSONObject d = cargar();
            if (vencer(d)) guardar(d);
            return d.optJSONObject("sesion") != null;
        } catch (Exception e) {
            return false;
        }
    }

    public synchronized JSONObject iniciar(JSONObject p) throws Exception {
        String modo = p.optString("modo", "reflexion");
        if (modo.equals("concentracion")) return iniciarFoco(p);
        JSONObject d = cargar();
        if (vencer(d)) guardar(d);
        JSONObject r = new JSONObject();

        if (modo.equals("notificacion")) {
            String msg = p.optString("mensaje", "").trim();
            if (msg.isEmpty()) return r.put("ok", false).put("error", "Escribe el mensaje.");
            String cat = p.optString("categoria", "").trim();
            String titulo = cat.isEmpty() ? "Recordatorio" : Character.toUpperCase(cat.charAt(0)) + cat.substring(1);
            long reflexionId = p.optLong("reflexionId", 0);
            boolean ok = salida.aviso(titulo, msg, reflexionId > 0 ? "reflexiones/" + reflexionId : "");
            long ahora = System.currentTimeMillis();
            JSONObject detalle = new JSONObject().put("mensaje", msg);
            if (reflexionId > 0) detalle.put("reflexionId", reflexionId);
            if (p.optLong("objetivoId", 0) > 0) detalle.put("objetivoId", p.optLong("objetivoId"));
            registrar(d, "notificacion", ahora, ahora, ok ? "completado" : "error", detalle);
            guardar(d);
            if (!ok) return r.put("ok", false).put("error", "No se pudo mostrar la notificación. Revisa el permiso de notificaciones.");
            return r.put("ok", true);
        }

        if (d.optJSONObject("sesion") != null) return r.put("ok", false).put("error", "Ya hay un bloqueo activo.");

        long ahora = System.currentTimeMillis();
        JSONObject s = new JSONObject();
        s.put("tipo", modo);
        s.put("inicio", ahora);
        if (p.optLong("coleccionId", 0) > 0) s.put("coleccionId", p.optLong("coleccionId"));
        if (p.optBoolean("foco")) s.put("foco", true); // bloqueo que acompaña a una sesión de concentración
        List<String> lista = listarMedia();
        Collections.shuffle(lista);
        s.put("archivos", new JSONArray(lista));

        if (modo.equals("tiempo")) {
            long fin;
            String etiqueta;
            String hasta = p.optString("hasta", "");
            if (!hasta.isEmpty()) {
                int m = minutos(hasta);
                Calendar c = Calendar.getInstance();
                c.set(Calendar.HOUR_OF_DAY, m / 60);
                c.set(Calendar.MINUTE, m % 60);
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                fin = c.getTimeInMillis();
                if (fin <= ahora) fin += 86400000L;
                etiqueta = "hasta las " + hasta;
            } else {
                int mn = p.optInt("minutos", 0);
                if (mn <= 0) mn = 10;
                fin = ahora + mn * 60000L;
                etiqueta = "por " + mn + " min";
            }
            s.put("fin", Math.min(fin, ahora + 12L * 3600000L)); // máximo 12 horas
            s.put("etiqueta", etiqueta);
        } else {
            int pal = p.optInt("palabras", 0);
            s.put("palabras", Math.max(1, Math.min(pal <= 0 ? 50 : pal, 1000)));
        }

        d.put("sesion", s);
        guardar(d);
        salida.lanzarBloqueo();
        return r.put("ok", true);
    }

    /* ---------- programados ---------- */

    /** ¿Este día (1 = lunes … 7 = domingo) está permitido? Sin lista, todos los días. */
    private static boolean diaPermitido(JSONArray dias, Calendar c) {
        if (dias == null || dias.length() == 0) return true;
        int dow = c.get(Calendar.DAY_OF_WEEK);
        int iso = dow == Calendar.SUNDAY ? 7 : dow - 1;
        for (int i = 0; i < dias.length(); i++) if (dias.optInt(i) == iso) return true;
        return false;
    }

    /** Próximo momento en que debe sonar un programado, o -1 si ya no hay próximo. */
    static long proximo(JSONObject p, long ahora) {
        try {
            int m = minutos(p.optString("hora", "00:00"));
            if (p.optBoolean("diario")) {
                JSONArray dias = p.optJSONArray("dias");
                Calendar inicio = null;
                String[] f = p.optString("fecha", "").split("-");
                if (f.length == 3) {
                    inicio = Calendar.getInstance();
                    inicio.clear();
                    inicio.set(Integer.parseInt(f[0].trim()), Integer.parseInt(f[1].trim()) - 1, Integer.parseInt(f[2].trim()), 0, 0, 0);
                }
                String ultimo = p.optString("ultimo", "");
                for (int i = 0; i < 15; i++) {
                    Calendar c = Calendar.getInstance();
                    c.setTimeInMillis(ahora);
                    c.add(Calendar.DAY_OF_YEAR, i);
                    c.set(Calendar.HOUR_OF_DAY, m / 60);
                    c.set(Calendar.MINUTE, m % 60);
                    c.set(Calendar.SECOND, 0);
                    c.set(Calendar.MILLISECOND, 0);
                    if (c.getTimeInMillis() <= ahora) continue;
                    if (inicio != null && c.before(inicio)) continue;
                    if (!diaPermitido(dias, c)) continue;
                    if (fecha(c).equals(ultimo)) continue;
                    return c.getTimeInMillis();
                }
                return -1;
            }
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(ahora);
            String[] f = p.optString("fecha", "").split("-");
            c.set(Integer.parseInt(f[0]), Integer.parseInt(f[1]) - 1, Integer.parseInt(f[2]), m / 60, m % 60, 0);
            c.set(Calendar.MILLISECOND, 0);
            long objetivo = c.getTimeInMillis();
            if (objetivo > ahora) return objetivo;
            long creado = p.optLong("id", ahora);
            if (creado < objetivo && ahora - objetivo <= 24L * 60L * 60L * 1000L) return ahora;
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private boolean avisoFinalActivo(JSONObject d) {
        return cfgFoco(d).optBoolean("avisoFinal", true);
    }

    /** Pares {id, momento} para programar alarmas; recupera ejecuciones únicas vencidas hasta 24 h. */
    public synchronized List<long[]> alarmas() throws Exception {
        JSONObject d = cargar();
        boolean cambio = vencer(d);
        JSONArray ps = d.getJSONArray("programas");
        JSONArray vivos = new JSONArray();
        List<long[]> r = new ArrayList<long[]>();
        long ahora = System.currentTimeMillis();
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.getJSONObject(i);
            long t = proximo(p, ahora);
            if (t < 0) {
                if (!p.optBoolean("diario")) {
                    registrar(d, p.optString("modo", "reflexion"), p.optLong("id", ahora),
                            Math.max(p.optLong("id", ahora), ahora), "omitido",
                            new JSONObject().put("motivo", "La fecha programada ya pasó o el teléfono estaba apagado."));
                }
                continue;
            }
            vivos.put(p);
            r.add(new long[]{p.optLong("id"), t});
        }
        cambio |= vivos.length() != ps.length();
        JSONObject foco = d.optJSONObject("foco");
        String avisoTarde = null;
        if (foco != null) {
            if (foco.optLong("fin") > ahora) {
                r.add(new long[]{FOCO_ID, foco.optLong("fin")});
            } else {
                // terminó mientras el teléfono estaba apagado o la app cerrada: se cierra y se avisa tarde
                avisoTarde = foco.optString("objetivo", "");
                cerrarFoco(d, "completada", foco.optLong("fin"));
                cambio = true;
            }
        }
        if (cambio) {
            d.put("programas", vivos);
            guardar(d);
        }
        if (avisoTarde != null && avisoFinalActivo(d))
            salida.aviso("Concentración terminada", avisoTarde.isEmpty() ? "Tu sesión terminó." : "Terminó tu sesión: " + avisoTarde, "concentracion");
        return r;
    }

    /** Se llama cuando suena la alarma de un programado. */
    public synchronized void disparar(String id) throws Exception {
        JSONObject d = cargar();
        if (String.valueOf(FOCO_ID).equals(id)) {
            JSONObject f = d.optJSONObject("foco");
            if (f == null || f.optLong("fin") > System.currentTimeMillis() + 5000) return; // alarma antigua o ya cerrada
            String objetivo = f.optString("objetivo", "");
            cerrarFoco(d, "completada", f.optLong("fin"));
            guardar(d);
            if (avisoFinalActivo(d))
                salida.aviso("Concentración terminada",
                        objetivo.isEmpty() ? "Tu sesión ha terminado." : "Terminó tu sesión: " + objetivo, "concentracion");
            salida.vigilar();
            return;
        }
        JSONArray ps = d.getJSONArray("programas");
        JSONObject p = null;
        for (int i = 0; i < ps.length(); i++) {
            JSONObject x = ps.getJSONObject(i);
            if (String.valueOf(x.optLong("id")).equals(id)) p = x;
        }
        if (p == null) return;
        if (p.optBoolean("diario")) {
            if (hoy().equals(p.optString("ultimo", ""))) return; // ya se disparó hoy
            p.put("ultimo", hoy());
        } else {
            d.put("programas", sin(ps, id));
        }
        guardar(d);
        boolean foco = "concentracion".equals(p.optString("modo"));
        JSONObject resultado = foco ? iniciarFoco(new JSONObject(p.toString()).put("origen", "programada")) : iniciar(p);
        if (foco && resultado.optBoolean("ok"))
            salida.aviso("Concentración iniciada", p.optString("objetivo") + " · " + p.optInt("duracion", 25) + " min", "concentracion");
        if (!resultado.optBoolean("ok") && !"notificacion".equals(p.optString("modo"))) {
            JSONObject h = cargar();
            long ahora = System.currentTimeMillis();
            registrar(h, p.optString("modo", "reflexion"), ahora, ahora, "omitido",
                    new JSONObject().put("motivo", resultado.optString("error", "No se pudo iniciar.")));
            guardar(h);
        }
    }

    /* ---------- API que usan las páginas ---------- */

    public synchronized String api(String metodo, String url, String cuerpo) {
        try {
            JSONObject b = (cuerpo == null || cuerpo.trim().isEmpty()) ? new JSONObject() : new JSONObject(cuerpo);
            return String.valueOf(rutear(metodo, url, b));
        } catch (Exception e) {
            cache = null; // se descartan cambios a medias en memoria: se vuelve a leer lo que hay en disco
            String msg = (e instanceof IOException && e.getMessage() != null) ? e.getMessage() : String.valueOf(e);
            return "{\"ok\":false,\"error\":" + JSONObject.quote(msg) + "}";
        }
    }

    private static JSONObject ok() throws Exception {
        return new JSONObject().put("ok", true);
    }

    /* ================= Biblioteca: colecciones, imágenes, frases, etiquetas y búsqueda ================= */

    private static final int MAX_HISTORIAL = 3000;
    private static final int MAX_ETIQUETAS = 12;
    private static final int MAX_LARGO_ETIQUETA = 32;
    private static final List<String> CATEGORIAS_BASE =
            Arrays.asList("Filosofía", "Naturaleza", "Arte", "Ciencia", "Literatura", "Objetivos", "Personal");
    /** Listas de datos cuyos elementos pueden llevar etiquetas. */
    private static final String[] CON_ETIQUETAS = {"reflexiones", "objetivos", "concentraciones", "frases", "imagenes"};

    private static JSONObject error(String mensaje) throws Exception {
        return new JSONObject().put("ok", false).put("error", mensaje);
    }

    /** Minúsculas y sin acentos: así "reflexión" y "reflexion" se consideran iguales. */
    static String norm(String s) {
        if (s == null) return "";
        String t = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return t.toLowerCase(Locale.ROOT).trim();
    }

    private static String recortar(String s, int max) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").trim();
        return t.length() > max ? t.substring(0, max).trim() + "…" : t;
    }

    private static String fecha(long ts) {
        if (ts <= 0) return "";
        return new java.text.SimpleDateFormat("d MMM yyyy, HH:mm", new Locale("es")).format(new java.util.Date(ts));
    }

    /** Etiquetas sin '#', sin repetidas (ignorando mayúsculas y acentos) y con límites razonables. */
    static JSONArray limpiarEtiquetas(JSONArray entrada) {
        JSONArray salida = new JSONArray();
        Set<String> vistas = new HashSet<>();
        for (int i = 0; entrada != null && i < entrada.length() && salida.length() < MAX_ETIQUETAS; i++) {
            String t = entrada.optString(i, "").trim();
            while (t.startsWith("#")) t = t.substring(1).trim();
            if (t.length() > MAX_LARGO_ETIQUETA) t = t.substring(0, MAX_LARGO_ETIQUETA).trim();
            if (t.isEmpty() || !vistas.add(norm(t))) continue;
            salida.put(t);
        }
        return salida;
    }

    private static boolean existeColeccion(JSONObject d, long id) {
        JSONArray a = d.optJSONArray("colecciones");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject c = a.optJSONObject(i);
            if (c != null && c.optLong("id") == id) return true;
        }
        return false;
    }

    private static void soltarColeccion(JSONArray a, String id) throws Exception {
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && String.valueOf(x.optLong("coleccionId")).equals(id)) x.put("coleccionId", 0);
        }
    }

    /** Al borrar una reflexión, se quitan sus vínculos con imágenes. */
    private static void desvincularReflexion(JSONArray imagenes, String id) throws Exception {
        for (int i = 0; i < imagenes.length(); i++) {
            JSONObject im = imagenes.optJSONObject(i);
            JSONArray ids = im == null ? null : im.optJSONArray("reflexionIds");
            if (ids == null) continue;
            JSONArray resto = new JSONArray();
            for (int j = 0; j < ids.length(); j++) if (!String.valueOf(ids.optLong(j)).equals(id)) resto.put(ids.optLong(j));
            im.put("reflexionIds", resto);
        }
    }

    /** Catálogo único de etiquetas: las creadas a mano más todas las usadas, con cuántos elementos usan cada una. */
    private static JSONArray resumenEtiquetas(JSONObject d) throws Exception {
        Map<String, String> nombres = new TreeMap<>();
        Map<String, Integer> total = new HashMap<>();
        JSONArray catalogo = d.optJSONArray("etiquetas");
        for (int i = 0; catalogo != null && i < catalogo.length(); i++) {
            String t = catalogo.optString(i).trim();
            if (!t.isEmpty() && !nombres.containsKey(norm(t))) nombres.put(norm(t), t);
        }
        for (String lista : CON_ETIQUETAS) {
            JSONArray a = d.optJSONArray(lista);
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                JSONArray tags = x == null ? null : x.optJSONArray("etiquetas");
                for (int j = 0; tags != null && j < tags.length(); j++) {
                    String t = tags.optString(j).trim();
                    if (t.isEmpty()) continue;
                    String clave = norm(t);
                    if (!nombres.containsKey(clave)) nombres.put(clave, t);
                    Integer n = total.get(clave);
                    total.put(clave, n == null ? 1 : n + 1);
                }
            }
        }
        JSONArray salida = new JSONArray();
        for (Map.Entry<String, String> e : nombres.entrySet()) {
            Integer n = total.get(e.getKey());
            salida.put(new JSONObject().put("nombre", e.getValue()).put("total", n == null ? 0 : n));
        }
        return salida;
    }

    /** Cambia una etiqueta por otra (o la quita si el nombre nuevo está vacío) sin dejar repetidas. */
    private static JSONArray cambiarEtiqueta(JSONArray tags, String de, String nuevo) {
        JSONArray salida = new JSONArray();
        Set<String> vistas = new HashSet<>();
        for (int i = 0; tags != null && i < tags.length(); i++) {
            String t = tags.optString(i).trim();
            if (norm(t).equals(norm(de))) t = nuevo;
            if (t.isEmpty() || !vistas.add(norm(t))) continue;
            salida.put(t);
        }
        return salida;
    }

    private static boolean tieneEtiqueta(JSONArray tags, String clave) {
        for (int i = 0; tags != null && i < tags.length(); i++) if (norm(tags.optString(i)).equals(clave)) return true;
        return false;
    }

    /** Búsqueda por texto (sobre los campos indicados y las etiquetas) o por etiqueta exacta. */
    private static boolean coincide(String t, boolean porEtiqueta, JSONArray tags, String... campos) {
        if (porEtiqueta) return tieneEtiqueta(tags, t);
        StringBuilder sb = new StringBuilder();
        for (String c : campos) if (c != null) sb.append(c).append(' ');
        for (int i = 0; tags != null && i < tags.length(); i++) sb.append(tags.optString(i)).append(' ');
        return norm(sb.toString()).contains(t);
    }

    private static JSONObject resultado(String tipo, Object id, String titulo, String sub, String ruta) throws Exception {
        return new JSONObject().put("tipo", tipo).put("id", id).put("titulo", titulo).put("sub", sub).put("ruta", ruta);
    }

    /** Resultados de la búsqueda global ({@code porEtiqueta} false) o de una etiqueta concreta (true). */
    private JSONArray buscarContenido(JSONObject d, String t, boolean porEtiqueta) throws Exception {
        final int cupo = porEtiqueta ? 60 : 12;
        JSONArray salida = new JSONArray();
        int n;

        JSONArray refs = d.getJSONArray("reflexiones"); // las nuevas se añaden al final
        n = 0;
        for (int i = refs.length() - 1; i >= 0 && n < cupo; i--) {
            JSONObject x = refs.optJSONObject(i);
            if (x == null || !coincide(t, porEtiqueta, x.optJSONArray("etiquetas"),
                    x.optString("titulo"), x.optString("texto"), x.optString("categoria"))) continue;
            String titulo = x.optString("titulo").trim();
            if (titulo.isEmpty()) titulo = recortar(x.optString("texto"), 50);
            salida.put(resultado("reflexion", x.optLong("id"), titulo, x.optString("categoria"), "/reflexiones/" + x.optLong("id")));
            n++;
        }

        JSONArray objs = d.getJSONArray("objetivos");
        n = 0;
        for (int i = 0; i < objs.length() && n < cupo; i++) {
            JSONObject x = objs.optJSONObject(i);
            if (x == null || !coincide(t, porEtiqueta, x.optJSONArray("etiquetas"), x.optString("nombre"), x.optString("descripcion"))) continue;
            salida.put(resultado("objetivo", x.optLong("id"), x.optString("nombre"), x.optString("estado"), "/objetivos"));
            n++;
        }

        JSONArray ses = d.getJSONArray("concentraciones"); // las nuevas van primero
        n = 0;
        for (int i = 0; i < ses.length() && n < cupo; i++) {
            JSONObject x = ses.optJSONObject(i);
            if (x == null || !coincide(t, porEtiqueta, x.optJSONArray("etiquetas"), x.optString("objetivo"), x.optString("nota"))) continue;
            String titulo = x.optString("objetivo").trim();
            salida.put(resultado("concentracion", x.optLong("id"), titulo.isEmpty() ? "Sesión" : titulo, fecha(x.optLong("inicio")), "/historial"));
            n++;
        }

        Map<Long, String> colecciones = new HashMap<>();
        JSONArray cols = d.getJSONArray("colecciones");
        for (int i = 0; i < cols.length(); i++) {
            JSONObject c = cols.optJSONObject(i);
            if (c != null) colecciones.put(c.optLong("id"), c.optString("nombre"));
        }

        JSONArray frases = d.getJSONArray("frases");
        n = 0;
        for (int i = frases.length() - 1; i >= 0 && n < cupo; i--) {
            JSONObject x = frases.optJSONObject(i);
            if (x == null) continue;
            String col = colecciones.get(x.optLong("coleccionId"));
            if (!coincide(t, porEtiqueta, x.optJSONArray("etiquetas"), x.optString("texto"), x.optString("autor"),
                    x.optString("fuente"), x.optString("categoria"), col)) continue;
            salida.put(resultado("frase", x.optLong("id"), "“" + recortar(x.optString("texto"), 70) + "”", x.optString("autor"), "/coleccion"));
            n++;
        }

        JSONArray imgs = d.getJSONArray("imagenes");
        List<String> existentes = listarMedia();
        n = 0;
        for (int i = 0; i < imgs.length() && n < cupo; i++) {
            JSONObject x = imgs.optJSONObject(i);
            if (x == null || !existentes.contains(x.optString("archivo"))) continue;
            String col = colecciones.get(x.optLong("coleccionId"));
            String categoria = x.optString("categoria", "Personal");
            if (!coincide(t, porEtiqueta, x.optJSONArray("etiquetas"), categoria, col)) continue;
            JSONObject r = resultado("imagen", x.optString("archivo"),
                    col != null ? col : ("Personal".equals(categoria) ? "Imagen" : categoria),
                    col != null ? categoria : "", "/coleccion");
            salida.put(r.put("archivo", x.optString("archivo")));
            n++;
        }

        if (!porEtiqueta) { // notificaciones y bloqueos; el resto del historial ya aparece como sesión o reflexión
            JSONArray hist = d.getJSONArray("historial");
            n = 0;
            for (int i = 0; i < hist.length() && n < 10; i++) {
                JSONObject e = hist.optJSONObject(i);
                JSONObject det = e == null ? null : e.optJSONObject("detalle");
                if (det == null) continue;
                String tipo = e.optString("tipo");
                String texto;
                if (tipo.equals("notificacion")) texto = det.optString("mensaje");
                else if (tipo.equals("tiempo")) texto = "Bloqueo " + det.optString("etiqueta");
                else continue;
                if (!norm(texto).contains(t)) continue;
                salida.put(resultado("historial", e.optLong("id"), recortar(texto, 60), fecha(e.optLong("inicio")), "/historial"));
                n++;
            }
        }
        return salida;
    }

    /** Rutas de la biblioteca. Devuelve null si la ruta no es de este grupo. */
    private Object biblioteca(String metodo, String ruta, JSONObject b, JSONObject d) throws Exception {
        long ahora = System.currentTimeMillis();

        // ---- Colecciones
        if (ruta.equals("/api/colecciones")) {
            JSONArray a = d.getJSONArray("colecciones");
            if (metodo.equals("GET")) return a;
            String nombre = b.optString("nombre", "").trim();
            if (nombre.isEmpty()) return error("Escribe un nombre para la colección.");
            if (nombre.length() > 40) return error("El nombre admite hasta 40 caracteres.");
            long id = b.optLong("id", 0);
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c != null && c.optLong("id") != id && norm(c.optString("nombre")).equals(norm(nombre)))
                    return error("Ya existe una colección con ese nombre.");
            }
            if (id > 0) { // renombrar
                for (int i = 0; i < a.length(); i++) {
                    JSONObject c = a.optJSONObject(i);
                    if (c != null && c.optLong("id") == id) {
                        c.put("nombre", nombre);
                        guardar(d);
                        return ok().put("id", id);
                    }
                }
                return error("No se encontró la colección.");
            }
            a.put(new JSONObject().put("id", ahora).put("nombre", nombre).put("creado", ahora));
            guardar(d);
            return ok().put("id", ahora);
        }
        if (ruta.startsWith("/api/colecciones/") && metodo.equals("DELETE")) {
            String id = ruta.substring("/api/colecciones/".length());
            d.put("colecciones", sin(d.getJSONArray("colecciones"), id));
            soltarColeccion(d.getJSONArray("imagenes"), id); // las imágenes y frases no se borran, quedan sin colección
            soltarColeccion(d.getJSONArray("frases"), id);
            guardar(d);
            return ok();
        }

        // ---- Imágenes
        if (ruta.equals("/api/coleccion/items")) {
            JSONArray salida = new JSONArray();
            JSONArray imgs = d.getJSONArray("imagenes");
            for (String archivo : listarMedia()) {
                JSONObject meta = null;
                for (int i = 0; i < imgs.length() && meta == null; i++) {
                    JSONObject z = imgs.optJSONObject(i);
                    if (z != null && archivo.equals(z.optString("archivo"))) meta = z;
                }
                JSONObject item = meta != null ? new JSONObject(meta.toString())
                        : new JSONObject().put("categoria", "Personal").put("coleccionId", 0)
                                .put("etiquetas", new JSONArray()).put("reflexionIds", new JSONArray());
                salida.put(item.put("archivo", archivo));
            }
            return salida;
        }
        if (ruta.equals("/api/coleccion/imagen")) {
            String archivo = b.optString("archivo", "");
            if (!listarMedia().contains(archivo)) return error("La imagen no existe.");
            String categoria = b.optString("categoria", "Personal").trim();
            if (categoria.isEmpty()) categoria = "Personal";
            if (categoria.length() > 30) categoria = categoria.substring(0, 30).trim();
            long coleccionId = b.optLong("coleccionId", 0);
            if (coleccionId > 0 && !existeColeccion(d, coleccionId)) coleccionId = 0;

            Set<Long> reflexiones = new HashSet<>(); // solo se vinculan reflexiones que existen
            JSONArray rs = d.getJSONArray("reflexiones");
            for (int i = 0; i < rs.length(); i++) if (rs.optJSONObject(i) != null) reflexiones.add(rs.optJSONObject(i).optLong("id"));
            JSONArray vinculos = new JSONArray();
            JSONArray pedidos = b.optJSONArray("reflexionIds");
            for (int i = 0; pedidos != null && i < pedidos.length(); i++)
                if (reflexiones.remove(pedidos.optLong(i))) vinculos.put(pedidos.optLong(i));

            JSONObject x = new JSONObject().put("archivo", archivo).put("categoria", categoria)
                    .put("categoriaPropia", !CATEGORIAS_BASE.contains(categoria))
                    .put("coleccionId", coleccionId)
                    .put("etiquetas", limpiarEtiquetas(b.optJSONArray("etiquetas")))
                    .put("reflexionIds", vinculos);
            JSONArray a = d.getJSONArray("imagenes");
            boolean encontrada = false;
            for (int i = 0; i < a.length() && !encontrada; i++) {
                JSONObject old = a.optJSONObject(i);
                if (old != null && archivo.equals(old.optString("archivo"))) { a.put(i, x); encontrada = true; }
            }
            if (!encontrada) a.put(x);
            guardar(d);
            return ok();
        }

        // Desde una reflexión: fija qué imágenes quedan vinculadas a ella (las demás se desvinculan).
        if (ruta.equals("/api/coleccion/vinculos")) {
            long reflexionId = b.optLong("reflexionId", 0);
            boolean existe = false;
            JSONArray rs = d.getJSONArray("reflexiones");
            for (int i = 0; i < rs.length() && !existe; i++)
                existe = rs.optJSONObject(i) != null && rs.optJSONObject(i).optLong("id") == reflexionId;
            if (!existe) return error("No se encontró la reflexión.");
            Set<String> elegidas = new HashSet<>();
            JSONArray pedidas = b.optJSONArray("archivos");
            for (int i = 0; pedidas != null && i < pedidas.length(); i++) elegidas.add(pedidas.optString(i));
            JSONArray imgs = d.getJSONArray("imagenes");
            for (String archivo : listarMedia()) {
                boolean quiere = elegidas.contains(archivo);
                JSONObject meta = null;
                for (int i = 0; i < imgs.length() && meta == null; i++) {
                    JSONObject z = imgs.optJSONObject(i);
                    if (z != null && archivo.equals(z.optString("archivo"))) meta = z;
                }
                if (meta == null) {
                    if (!quiere) continue; // una imagen sin organizar solo se registra si se vincula
                    meta = new JSONObject().put("archivo", archivo).put("categoria", "Personal").put("categoriaPropia", false)
                            .put("coleccionId", 0).put("etiquetas", new JSONArray()).put("reflexionIds", new JSONArray());
                    imgs.put(meta);
                }
                JSONArray ids = meta.optJSONArray("reflexionIds");
                JSONArray nuevos = new JSONArray();
                boolean estaba = false;
                for (int j = 0; ids != null && j < ids.length(); j++) {
                    long v = ids.optLong(j);
                    if (v == reflexionId) {
                        if (!quiere || estaba) continue; // se quita, o era un duplicado
                        estaba = true;
                    }
                    nuevos.put(v);
                }
                if (quiere && !estaba) nuevos.put(reflexionId);
                meta.put("reflexionIds", nuevos);
            }
            guardar(d);
            return ok();
        }

        // ---- Frases y citas
        if (ruta.equals("/api/frases")) {
            JSONArray a = d.getJSONArray("frases");
            if (metodo.equals("GET")) return a;
            String texto = b.optString("texto", "").trim();
            if (texto.isEmpty()) return error("Escribe una frase.");
            if (texto.length() > 500) return error("Guarda solo frases o citas breves (máximo 500 caracteres).");
            String categoria = b.optString("categoria", "Personal").trim();
            if (categoria.isEmpty()) categoria = "Personal";
            if (categoria.length() > 30) categoria = categoria.substring(0, 30).trim();
            long coleccionId = b.optLong("coleccionId", 0);
            if (coleccionId > 0 && !existeColeccion(d, coleccionId)) coleccionId = 0;
            long id = b.optLong("id", 0);
            JSONObject x = new JSONObject().put("id", id > 0 ? id : ahora).put("texto", texto)
                    .put("autor", recortar(b.optString("autor", ""), 80)).put("fuente", recortar(b.optString("fuente", ""), 120))
                    .put("categoria", categoria).put("coleccionId", coleccionId)
                    .put("etiquetas", limpiarEtiquetas(b.optJSONArray("etiquetas"))).put("creado", ahora);
            if (id > 0) { // editar
                for (int i = 0; i < a.length(); i++) {
                    JSONObject old = a.optJSONObject(i);
                    if (old != null && old.optLong("id") == id) {
                        x.put("creado", old.optLong("creado", ahora));
                        a.put(i, x);
                        guardar(d);
                        return ok();
                    }
                }
                return error("No se encontró la frase.");
            }
            a.put(x);
            guardar(d);
            return ok();
        }
        if (ruta.startsWith("/api/frases/") && metodo.equals("DELETE")) {
            d.put("frases", sin(d.getJSONArray("frases"), ruta.substring("/api/frases/".length())));
            guardar(d);
            return ok();
        }

        // ---- Etiquetas compartidas
        if (ruta.equals("/api/etiquetas")) {
            JSONArray resumen = resumenEtiquetas(d);
            if (metodo.equals("GET")) {
                JSONArray nombres = new JSONArray();
                for (int i = 0; i < resumen.length(); i++) nombres.put(resumen.getJSONObject(i).optString("nombre"));
                return nombres;
            }
            JSONArray limpia = limpiarEtiquetas(new JSONArray().put(b.optString("nombre", "")));
            if (limpia.length() == 0) return error("Escribe una etiqueta.");
            String nueva = limpia.getString(0);
            JSONArray catalogo = d.getJSONArray("etiquetas");
            if (!tieneEtiqueta(catalogo, norm(nueva))) {
                catalogo.put(nueva);
                guardar(d);
            }
            return ok();
        }
        if (ruta.equals("/api/etiquetas/resumen")) return resumenEtiquetas(d);
        if (ruta.equals("/api/etiquetas/items")) {
            String t = norm(b.optString("nombre", ""));
            return t.isEmpty() ? new JSONArray() : buscarContenido(d, t, true);
        }
        if (ruta.equals("/api/etiquetas/renombrar")) { // nuevo vacío = eliminar la etiqueta de todos los elementos
            String de = b.optString("de", "").trim();
            if (de.isEmpty()) return error("Falta la etiqueta.");
            JSONArray limpia = limpiarEtiquetas(new JSONArray().put(b.optString("a", "")));
            String nuevo = limpia.length() == 0 ? "" : limpia.getString(0);
            if (!b.optString("a", "").trim().isEmpty() && nuevo.isEmpty()) return error("Nombre de etiqueta no válido.");
            for (String lista : CON_ETIQUETAS) {
                JSONArray a = d.getJSONArray(lista);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject x = a.optJSONObject(i);
                    if (x != null && x.optJSONArray("etiquetas") != null)
                        x.put("etiquetas", cambiarEtiqueta(x.optJSONArray("etiquetas"), de, nuevo));
                }
            }
            JSONArray catalogo = cambiarEtiqueta(d.getJSONArray("etiquetas"), de, nuevo);
            if (!nuevo.isEmpty() && !tieneEtiqueta(catalogo, norm(nuevo))) catalogo.put(nuevo);
            d.put("etiquetas", catalogo);
            guardar(d);
            return ok();
        }

        // ---- Búsqueda global
        if (ruta.equals("/api/buscar")) {
            String t = norm(b.optString("q", ""));
            while (t.startsWith("#")) t = t.substring(1).trim();
            return t.length() < 2 ? new JSONArray() : buscarContenido(d, t, false);
        }
        return null;
    }

    private Object rutear(String metodo, String url, JSONObject b) throws Exception {
        String ruta = url;
        int q = ruta.indexOf('?');
        if (q >= 0) ruta = ruta.substring(0, q);
        JSONObject d = cargar();
        if (vencer(d)) guardar(d);

        if (ruta.equals("/api/media")) return new JSONArray(listarMedia());

        Object lib = biblioteca(metodo, ruta, b, d);
        if (lib != null) return lib;
        Object p3 = parte3(metodo, ruta, b, d);
        if (p3 != null) return p3;

        // Objetivos personales: CRUD local, vinculable con sesiones, recordatorios y reflexiones.
        if (ruta.equals("/api/objetivos")) {
            JSONArray a = d.getJSONArray("objetivos");
            if (metodo.equals("GET")) return a;
            String nombre = b.optString("nombre", "").trim();
            if (nombre.isEmpty()) return new JSONObject().put("ok", false).put("error", "Escribe un nombre para el objetivo.");
            JSONObject x = new JSONObject(); long ts = System.currentTimeMillis();
            x.put("id", b.optLong("id", ts)); x.put("nombre", nombre);
            x.put("descripcion", b.optString("descripcion", "").trim());
            x.put("creado", b.optLong("creado", ts)); x.put("fechaObjetivo", b.optString("fechaObjetivo", ""));
            String estado = b.optString("estado", "activo");
            if (!Arrays.asList("activo", "pausado", "completado").contains(estado)) estado = "activo";
            x.put("estado", estado); x.put("imagen", b.optString("imagen", "")); x.put("etiquetas", limpiarEtiquetas(b.optJSONArray("etiquetas")));
            if (b.has("id")) { JSONArray n = new JSONArray(); boolean found=false; for(int i=0;i<a.length();i++){JSONObject old=a.getJSONObject(i); if(old.optLong("id")==x.optLong("id")){n.put(x);found=true;}else n.put(old);} if(!found)n.put(x); d.put("objetivos",n); }
            else a.put(x);
            guardar(d); return ok().put("id", x.optLong("id"));
        }
        if (ruta.startsWith("/api/objetivos/") && metodo.equals("DELETE")) {
            d.put("objetivos", sin(d.getJSONArray("objetivos"), ruta.substring("/api/objetivos/".length()))); guardar(d); return ok();
        }
        if (ruta.equals("/api/concentraciones")) {
            JSONArray a = d.getJSONArray("concentraciones");
            if (metodo.equals("GET")) return a;
            long ts = System.currentTimeMillis();
            guardarConcentracion(d, b.optLong("objetivoId", 0), b.optString("objetivo", ""), b.optInt("duracion", 25),
                    b.optLong("inicio", ts), b.optLong("fin", ts), b.optString("estado", "completada"), b.optString("nota", ""));
            guardar(d);
            return ok();
        }

        // Sesión de concentración en curso: vive en data.json y una alarma avisa al terminar,
        // así que sigue funcionando aunque la app esté cerrada.
        if (ruta.equals("/api/foco")) {
            JSONObject f = d.optJSONObject("foco");
            if (f == null) return new JSONObject().put("activa", false);
            if (f.optLong("fin") <= System.currentTimeMillis()) {
                cerrarFoco(d, "completada", f.optLong("fin"));
                guardar(d);
                salida.reprogramar();
                return new JSONObject().put("activa", false).put("terminada", true)
                        .put("objetivo", f.optString("objetivo")).put("objetivoId", f.optLong("objetivoId"));
            }
            return new JSONObject(f.toString()).put("activa", true);
        }
        if (ruta.equals("/api/foco/iniciar")) return iniciarFoco(b);
        if (ruta.equals("/api/foco/terminar")) {
            JSONObject f = d.optJSONObject("foco");
            if (f == null) return ok().put("sesion", false);
            long ahora = System.currentTimeMillis();
            boolean completa = ahora >= f.optLong("fin") - 1500;
            if (!completa && f.optBoolean("bloquear"))
                return new JSONObject().put("ok", false).put("error", "El teléfono sigue bloqueado hasta que termine la sesión.");
            cerrarFoco(d, completa ? "completada" : "interrumpida", ahora);
            guardar(d);
            salida.reprogramar();
            salida.vigilar();
            return ok().put("sesion", true).put("estado", completa ? "completada" : "interrumpida");
        }
        // Fin de sesión pendiente de atender: lo consulta la pantalla para ofrecer la reflexión, una sola vez.
        if (ruta.equals("/api/foco/fin")) {
            JSONObject fp = d.optJSONObject("finPendiente");
            if (metodo.equals("POST")) {
                if (fp != null) { d.remove("finPendiente"); guardar(d); }
                return ok();
            }
            if (fp != null && System.currentTimeMillis() - fp.optLong("fin") > 12L * 3600000L) {
                d.remove("finPendiente"); guardar(d); fp = null;
            }
            return fp == null ? new JSONObject().put("pendiente", false)
                    : new JSONObject(fp.toString()).put("pendiente", true);
        }

        // Borrador de la reflexión que se está escribiendo (se guarda en el teléfono cada pocos segundos).
        if (ruta.equals("/api/borrador")) {
            if (metodo.equals("GET")) {
                JSONObject x = d.optJSONObject("borrador");
                return x == null ? new JSONObject() : x;
            }
            if (metodo.equals("DELETE")) {
                if (d.has("borrador")) { d.remove("borrador"); guardar(d); }
                return ok();
            }
            b.put("ts", System.currentTimeMillis());
            d.put("borrador", b);
            guardar(d);
            return ok();
        }
        if (ruta.startsWith("/api/categorias/") && metodo.equals("DELETE")) {
            String n = URLDecoder.decode(ruta.substring("/api/categorias/".length()), "UTF-8");
            JSONArray a = d.getJSONArray("categorias"), nu = new JSONArray();
            for (int i = 0; i < a.length(); i++) if (!a.optString(i).equalsIgnoreCase(n)) nu.put(a.optString(i));
            d.put("categorias", nu);
            guardar(d);
            return ok();
        }
        if (ruta.equals("/api/categorias")) {
            JSONArray a=d.getJSONArray("categorias");
            if(metodo.equals("GET")) return a;
            String nombre=b.optString("nombre","").trim(); if(nombre.isEmpty()) return new JSONObject().put("ok",false).put("error","Escribe un nombre de categoría.");
            for(int i=0;i<a.length();i++) if(a.optString(i).equalsIgnoreCase(nombre)) return ok();
            a.put(nombre); guardar(d); return ok();
        }

        if (ruta.startsWith("/api/media/") && metodo.equals("DELETE")) {
            String n = URLDecoder.decode(ruta.substring("/api/media/".length()), "UTF-8");
            String nombreArchivo = new File(n).getName();
            new File(media, nombreArchivo).delete();
            archivoMiniatura(nombreArchivo).delete();
            JSONArray imgs = d.getJSONArray("imagenes"), keep = new JSONArray();
            for (int i = 0; i < imgs.length(); i++) {
                JSONObject im = imgs.optJSONObject(i);
                if (im != null && !nombreArchivo.equals(im.optString("archivo"))) keep.put(im);
            }
            d.put("imagenes", keep);
            guardar(d);
            return ok();
        }

        if (ruta.equals("/api/programas")) {
            if (metodo.equals("GET")) return d.getJSONArray("programas");
            String horaProg = b.optString("hora", "");
            String fechaProg = b.optString("fecha", "");
            if (horaProg.isEmpty() || (!b.optBoolean("diario") && fechaProg.isEmpty()))
                return new JSONObject().put("ok", false).put("error", "Indica una fecha y una hora válidas.");
            long creado = System.currentTimeMillis();
            JSONObject validacion = new JSONObject();
            validacion.put("id", creado);
            validacion.put("hora", horaProg);
            validacion.put("fecha", fechaProg);
            validacion.put("diario", b.optBoolean("diario"));
            if (!b.optBoolean("diario") && proximo(validacion, creado) < 0)
                return new JSONObject().put("ok", false).put("error", "La fecha y hora elegidas ya pasaron. Elige un momento futuro.");
            JSONObject x = new JSONObject();
            x.put("id", creado);
            x.put("modo", b.optString("modo", "reflexion"));
            x.put("hora", b.optString("hora", ""));
            x.put("fecha", b.optString("fecha", ""));
            x.put("diario", b.optBoolean("diario"));
            x.put("palabras", b.optInt("palabras", 50));
            x.put("hasta", b.optString("hasta", ""));
            x.put("minutos", b.optInt("minutos", 0));
            x.put("mensaje", b.optString("mensaje", "").trim());
            x.put("categoria", b.optString("categoria", "propósitos"));
            x.put("objetivoId", b.optLong("objetivoId", 0));
            x.put("reflexionId", b.optLong("reflexionId", 0));
            x.put("dias", Esquema.dias(b.optJSONArray("dias")));
            if (!Arrays.asList("reflexion", "tiempo", "notificacion", "concentracion").contains(x.optString("modo")))
                x.put("modo", "reflexion");
            if ("concentracion".equals(x.optString("modo"))) {
                String objetivo = b.optString("objetivo", "").trim();
                if (objetivo.isEmpty()) return error("Escribe el propósito de la sesión.");
                x.put("objetivo", recortarTexto(objetivo, 120));
                x.put("duracion", Math.max(1, Math.min(720, b.optInt("duracion", 25))));
                x.put("bloquear", b.optBoolean("bloquear"));
                x.put("coleccionId", b.optLong("coleccionId", 0));
                x.put("etiquetas", limpiarEtiquetas(b.optJSONArray("etiquetas")));
            }
            d.getJSONArray("programas").put(x);
            guardar(d);
            salida.reprogramar();
            return ok();
        }
        if (ruta.startsWith("/api/programas/") && metodo.equals("DELETE")) {
            d.put("programas", sin(d.getJSONArray("programas"), ruta.substring("/api/programas/".length())));
            guardar(d);
            salida.reprogramar();
            return ok();
        }

        if (ruta.equals("/api/iniciar")) return iniciar(b);

        if (ruta.equals("/api/reflexiones")) {
            JSONArray a=d.getJSONArray("reflexiones");
            if(metodo.equals("GET")) return a;
            String texto=b.optString("texto", "").trim(); if(texto.isEmpty()) return new JSONObject().put("ok",false).put("error","Escribe una reflexión.");
            long ts=System.currentTimeMillis(); JSONObject x=new JSONObject(); x.put("id",b.optLong("id",ts)); x.put("ts",b.optLong("ts",ts)); x.put("texto",texto); x.put("palabras",contar(texto));
            x.put("titulo",b.optString("titulo","")); x.put("categoria",b.optString("categoria","Personal")); x.put("etiquetas",limpiarEtiquetas(b.optJSONArray("etiquetas"))); x.put("favorita",b.optBoolean("favorita",false)); x.put("objetivoId",b.optLong("objetivoId",0));
            a.put(x); registrar(d,"reflexion",ts,ts,"completado",new JSONObject().put("palabras",x.optInt("palabras")).put("reflexionId",x.optLong("id")).put("titulo",x.optString("titulo"))); guardar(d); return ok().put("id",x.optLong("id"));
        }
        if (ruta.startsWith("/api/reflexiones/") && metodo.equals("PUT")) {
            String id=ruta.substring("/api/reflexiones/".length()); JSONArray a=d.getJSONArray("reflexiones"), n=new JSONArray(); boolean found=false;
            for(int i=0;i<a.length();i++){JSONObject old=a.getJSONObject(i); if(String.valueOf(old.optLong("id")).equals(id)){JSONObject x=new JSONObject(old.toString()); if(b.has("texto")){String t=b.optString("texto").trim();x.put("texto",t);x.put("palabras",contar(t));} if(b.has("titulo"))x.put("titulo",b.optString("titulo")); if(b.has("categoria"))x.put("categoria",b.optString("categoria")); if(b.has("etiquetas"))x.put("etiquetas",limpiarEtiquetas(b.optJSONArray("etiquetas"))); if(b.has("favorita"))x.put("favorita",b.optBoolean("favorita")); if(b.has("objetivoId"))x.put("objetivoId",b.optLong("objetivoId")); n.put(x);found=true;}else n.put(old);}
            if(!found)return new JSONObject().put("ok",false).put("error","No se encontró la reflexión."); d.put("reflexiones",n); guardar(d); return ok();
        }
        if (ruta.startsWith("/api/reflexiones/") && metodo.equals("DELETE")) {
            String idRef = ruta.substring("/api/reflexiones/".length());
            d.put("reflexiones", sin(d.getJSONArray("reflexiones"), idRef));
            desvincularReflexion(d.getJSONArray("imagenes"), idRef);
            limpiarReferenciasReflexion(d, idRef);
            guardar(d);
            return ok();
        }
        if (ruta.equals("/api/historial")) return d.getJSONArray("historial");

        if (ruta.equals("/api/sesion")) {
            JSONObject s = d.optJSONObject("sesion");
            JSONObject r = new JSONObject();
            r.put("v", 3);
            if (s == null) return r.put("activa", false);
            r.put("activa", true);
            r.put("tipo", s.optString("tipo", "reflexion"));
            r.put("inicio", s.optLong("inicio"));
            JSONArray ar = s.optJSONArray("archivos");
            r.put("archivos", ar == null ? new JSONArray() : ar);
            if (s.has("palabras")) r.put("palabras", s.optInt("palabras"));
            if (s.has("fin")) r.put("fin", s.optLong("fin"));
            if (s.has("etiqueta")) r.put("etiqueta", s.optString("etiqueta"));
            if (s.has("coleccionId")) r.put("coleccionId", s.optLong("coleccionId"));
            return r;
        }

        if (ruta.equals("/api/liberar")) {
            JSONObject e = d.optJSONObject("sesion");
            if (e == null) return ok();
            if ("tiempo".equals(e.optString("tipo"))) {
                return new JSONObject().put("ok", false).put("error", "Este bloqueo termina cuando llegue la hora.");
            }
            String texto = b.optString("texto", "").trim();
            int min = Math.max(1, Math.min(e.optInt("palabras", 1), 1000));
            if (contar(texto) < min) {
                return new JSONObject().put("ok", false).put("error", "Faltan palabras (mínimo " + min + ").");
            }
            long ts = System.currentTimeMillis();
            JSONObject r = new JSONObject();
            r.put("id", ts);
            r.put("ts", ts);
            r.put("texto", texto);
            r.put("palabras", contar(texto));
            insertar(d, "reflexiones", r, 100000);
            registrar(d, "reflexion", e.optLong("inicio"), ts, "completado",
                    new JSONObject().put("palabras", contar(texto)).put("reflexionId", ts));
            d.remove("sesion");
            guardar(d);
            return ok();
        }

        if (ruta.equals("/api/cancelar")) {
            terminar(d, "cancelado");
            guardar(d);
            return ok();
        }

        return new JSONObject().put("ok", false).put("error", "Ruta desconocida: " + ruta);
    }

    /* ================= Parte 3: configuración, perfil, datos, copias y exportación ================= */

    static final String MINIATURAS = ".miniaturas";
    private static final int MAX_COPIAS_MANUALES = 20;
    private static final int MAX_COPIAS_AUTOMATICAS = 5;
    private static final Pattern NOMBRE_COPIA = Pattern.compile("^[A-Za-z0-9_.\\-]{1,80}\\.zip$");
    private static final String[][] SECCIONES = {
            {"reflexiones", "Reflexiones"}, {"objetivos", "Objetivos"}, {"concentraciones", "Sesiones de concentración"},
            {"historial", "Historial de actividad"}, {"frases", "Frases y citas"}, {"colecciones", "Colecciones"},
            {"programas", "Recordatorios y horarios"}};
    private Respaldo.Paquete pendiente;
    private boolean pendienteTemporal;

    public File carpetaPerfil() { return new File(raiz, "perfil"); }
    public File carpetaCopias() { return new File(raiz, "copias"); }
    public File archivoMiniatura(String nombre) { return new File(new File(media, MINIATURAS), nombre + ".jpg"); }

    /** Archivos de media que aún no tienen miniatura. */
    public List<String> sinMiniatura() {
        List<String> r = new ArrayList<String>();
        for (String n : listarMedia()) if (!archivoMiniatura(n).isFile()) r.add(n);
        return r;
    }

    /** Foto de perfil actual, o null. */
    public synchronized File archivoFoto() {
        try {
            String n = cargar().getJSONObject("perfil").optString("foto");
            if (n.isEmpty()) return null;
            File f = new File(carpetaPerfil(), n);
            return f.isFile() ? f : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Registra la foto ya guardada en la carpeta de perfil y borra las anteriores. */
    public synchronized void fijarFoto(String nombre) throws Exception {
        if (!Esquema.seguroNombre(nombre).equals(nombre) || nombre.isEmpty() || !new File(carpetaPerfil(), nombre).isFile())
            throw new IOException("La foto no existe.");
        JSONObject d = cargar();
        d.getJSONObject("perfil").put("foto", nombre);
        guardar(d);
        File[] fs = carpetaPerfil().listFiles();
        for (int i = 0; fs != null && i < fs.length; i++) if (!fs[i].getName().equals(nombre)) fs[i].delete();
    }

    /** Quita de historial, recordatorios y vínculos de imágenes lo que apunta a la reflexión indicada (null = todas). */
    private static void limpiarReferenciasReflexion(JSONObject d, String id) throws Exception {
        JSONArray h = d.getJSONArray("historial");
        for (int i = 0; i < h.length(); i++) {
            JSONObject det = h.getJSONObject(i).optJSONObject("detalle");
            if (det == null || !det.has("reflexionId")) continue;
            if (id == null || String.valueOf(det.optLong("reflexionId")).equals(id)) {
                det.remove("reflexionId");
                det.remove("titulo");
            }
        }
        JSONArray ps = d.getJSONArray("programas");
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.getJSONObject(i);
            if (id == null || String.valueOf(p.optLong("reflexionId")).equals(id)) p.put("reflexionId", 0);
        }
        if (id == null) {
            JSONArray is = d.getJSONArray("imagenes");
            for (int i = 0; i < is.length(); i++) is.getJSONObject(i).put("reflexionIds", new JSONArray());
        }
    }

    private static boolean esActividad(JSONObject e) {
        String t = e.optString("tipo"), st = e.optString("estado");
        return !t.equals("notificacion") && !st.equals("cancelado") && !st.equals("omitido") && !st.equals("error");
    }

    private Object parte3(String metodo, String ruta, JSONObject b, JSONObject d) throws Exception {
        if (ruta.equals("/api/config")) {
            if (metodo.equals("GET")) return d.getJSONObject("config");
            JSONObject nueva = Esquema.validarConfig(d.getJSONObject("config"), b);
            d.put("config", nueva);
            guardar(d);
            salida.vigilar();
            return ok().put("config", nueva);
        }
        if (ruta.equals("/api/perfil")) {
            JSONObject p = d.getJSONObject("perfil");
            if (metodo.equals("GET")) return new JSONObject(p.toString());
            if (b.has("nombre")) p.put("nombre", recortarTexto(b.optString("nombre"), 40));
            if (b.has("descripcion")) p.put("descripcion", recortarTexto(b.optString("descripcion"), 300));
            if (b.optBoolean("quitarFoto")) {
                p.put("foto", "");
                File[] fs = carpetaPerfil().listFiles();
                for (int i = 0; fs != null && i < fs.length; i++) fs[i].delete();
            }
            if (p.optLong("creado") == 0) p.put("creado", System.currentTimeMillis());
            guardar(d);
            return ok().put("perfil", new JSONObject(p.toString()));
        }
        if (ruta.equals("/api/perfil/estadisticas")) return estadisticas(d);
        if (ruta.equals("/api/datos/resumen")) return resumenDatos(d);
        if (ruta.equals("/api/datos/borrar")) return borrarDatos(d, b);
        if (ruta.equals("/api/copias")) {
            if (metodo.equals("GET")) return listarCopias();
            if (contarCopias("copia-") >= MAX_COPIAS_MANUALES)
                return error("Ya tienes " + MAX_COPIAS_MANUALES + " copias locales. Elimina alguna para crear otra.");
            File f = crearCopiaLocal("copia");
            return ok().put("nombre", f.getName()).put("bytes", f.length());
        }
        if (ruta.startsWith("/api/copias/") && metodo.equals("DELETE")) {
            String n = URLDecoder.decode(ruta.substring("/api/copias/".length()), "UTF-8");
            if (!NOMBRE_COPIA.matcher(n).matches()) return error("Nombre de copia no válido.");
            File f = new File(carpetaCopias(), n);
            if (!f.isFile()) return error("No se encontró la copia.");
            if (pendiente != null && f.equals(pendiente.archivo)) descartarPendiente();
            return f.delete() ? ok() : error("No se pudo eliminar la copia.");
        }
        if (ruta.equals("/api/respaldo/previsualizar")) {
            String n = b.optString("copia", "");
            if (!NOMBRE_COPIA.matcher(n).matches()) return error("Nombre de copia no válido.");
            return previsualizarArchivo(new File(carpetaCopias(), n), false);
        }
        if (ruta.equals("/api/respaldo/aplicar")) return aplicarPendiente(b.optString("modo", ""), b.optBoolean("copiaAntes", true));
        if (ruta.equals("/api/respaldo/cancelar")) {
            descartarPendiente();
            return ok();
        }
        return null;
    }

    private JSONObject estadisticas(JSONObject d) throws Exception {
        JSONArray h = d.getJSONArray("historial"), cs = d.getJSONArray("concentraciones");
        Set<String> dias = new HashSet<String>();
        long primero = Long.MAX_VALUE;
        for (int i = 0; i < h.length(); i++) {
            JSONObject e = h.getJSONObject(i);
            long t = e.optLong("inicio");
            if (t > 0) primero = Math.min(primero, t);
            if (!esActividad(e) || t <= 0) continue;
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(t);
            dias.add(fecha(c));
        }
        int completadas = 0;
        long ms = 0;
        for (int i = 0; i < cs.length(); i++) {
            JSONObject x = cs.getJSONObject(i);
            String st = x.optString("estado");
            if (st.equals("completada")) completadas++;
            if (st.equals("completada") || st.equals("interrumpida")) ms += Math.max(0, x.optLong("fin") - x.optLong("inicio"));
        }
        JSONArray rs = d.getJSONArray("reflexiones");
        long palabras = 0;
        for (int i = 0; i < rs.length(); i++) {
            JSONObject x = rs.getJSONObject(i);
            palabras += x.optInt("palabras", 0);
            long t = x.optLong("ts");
            if (t > 0) primero = Math.min(primero, t);
        }
        int activos = 0, hechos = 0;
        JSONArray os = d.getJSONArray("objetivos");
        for (int i = 0; i < os.length(); i++) {
            String st = os.getJSONObject(i).optString("estado");
            if (st.equals("completado")) hechos++; else if (st.equals("activo")) activos++;
        }
        long creado = d.getJSONObject("perfil").optLong("creado");
        if (creado > 0) primero = Math.min(primero, creado);
        return new JSONObject().put("sesiones", completadas).put("minutos", ms / 60000L)
                .put("reflexiones", rs.length()).put("palabras", palabras)
                .put("diasActivos", dias.size()).put("objetivosActivos", activos).put("objetivosCompletados", hechos)
                .put("imagenes", listarMedia().size()).put("frases", d.getJSONArray("frases").length())
                .put("desde", primero == Long.MAX_VALUE ? 0 : primero);
    }

    private static long tamano(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long t = 0;
        File[] fs = f.listFiles();
        for (int i = 0; fs != null && i < fs.length; i++) t += tamano(fs[i]);
        return t;
    }

    private JSONObject resumenDatos(JSONObject d) throws Exception {
        JSONObject c = new JSONObject();
        for (Map.Entry<String, Integer> e : Esquema.conteos(d).entrySet()) c.put(e.getKey(), e.getValue());
        List<String> archivos = listarMedia();
        c.put("imagenes", archivos.size());
        long mediaBytes = 0;
        for (String n : archivos) mediaBytes += new File(media, n).length();
        return new JSONObject().put("conteos", c).put("datosBytes", tamano(db)).put("mediaBytes", mediaBytes)
                .put("copiasBytes", tamano(carpetaCopias())).put("copias", contarCopias(""))
                .put("ruta", raiz.getAbsolutePath()).put("esquema", Esquema.VERSION)
                .put("fotoPerfil", archivoFoto() != null);
    }

    private static void borrarRecursivo(File f) {
        if (f == null || !f.exists()) return;
        File[] fs = f.listFiles();
        for (int i = 0; fs != null && i < fs.length; i++) borrarRecursivo(fs[i]);
        f.delete();
    }

    /** Elimina restos de versiones anteriores de los datos (.bak, migraciones…): al borrar de verdad, no quedan copias ocultas. */
    private void purgarRestos() {
        File[] fs = raiz.listFiles();
        for (int i = 0; fs != null && i < fs.length; i++)
            if (fs[i].isFile() && fs[i].getName().startsWith("data.json") && !fs[i].getName().equals("data.json")) fs[i].delete();
    }

    private JSONObject borrarDatos(JSONObject d, JSONObject b) throws Exception {
        String alcance = b.optString("alcance", "");
        if (!Arrays.asList("reflexiones", "historial", "todo").contains(alcance)) return error("Elige qué quieres eliminar.");
        if (alcance.equals("todo")) {
            if (!"BORRAR".equals(b.optString("confirmar"))) return error("Escribe BORRAR para confirmar.");
            if (d.optJSONObject("sesion") != null)
                return error("Termina primero el bloqueo activo: no se pueden borrar los datos mientras el teléfono está bloqueado.");
        } else if (!b.optBoolean("confirmar")) {
            return error("Falta la confirmación.");
        }
        String nombreCopia = null;
        if (b.optBoolean("copiaAntes")) nombreCopia = crearCopiaLocal("antes-de-borrar").getName(); // si falla, no se borra nada
        JSONObject res = ok().put("alcance", alcance);
        if (alcance.equals("reflexiones")) {
            res.put("reflexiones", d.getJSONArray("reflexiones").length());
            limpiarReferenciasReflexion(d, null);
            d.put("reflexiones", new JSONArray());
            d.remove("borrador");
            guardar(d);
        } else if (alcance.equals("historial")) {
            res.put("historial", d.getJSONArray("historial").length()).put("sesiones", d.getJSONArray("concentraciones").length());
            d.put("historial", new JSONArray());
            d.put("concentraciones", new JSONArray());
            d.remove("finPendiente");
            guardar(d);
        } else {
            for (Map.Entry<String, Integer> e : Esquema.conteos(d).entrySet()) res.put(e.getKey(), e.getValue());
            descartarPendiente();
            guardar(Esquema.vacio());
            borrarRecursivo(media);
            media.mkdirs();
            borrarRecursivo(carpetaPerfil());
            File[] copias = carpetaCopias().listFiles();
            for (int i = 0; copias != null && i < copias.length; i++)
                if (nombreCopia == null || !copias[i].getName().equals(nombreCopia)) copias[i].delete();
            salida.reprogramar();
            salida.vigilar();
        }
        purgarRestos();
        return res.put("copia", nombreCopia == null ? JSONObject.NULL : nombreCopia);
    }

    /* ---------- copias locales ---------- */

    private int contarCopias(String prefijo) {
        File[] fs = carpetaCopias().listFiles();
        int n = 0;
        for (int i = 0; fs != null && i < fs.length; i++)
            if (fs[i].isFile() && fs[i].getName().endsWith(".zip") && fs[i].getName().startsWith(prefijo)) n++;
        return n;
    }

    /** Crea una copia de los datos (sin imágenes ni videos) en la carpeta privada de la app. */
    public synchronized File crearCopiaLocal(String prefijo) throws Exception {
        File dir = carpetaCopias();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No se pudo crear la carpeta de copias.");
        String base = prefijo + "-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File destino = new File(dir, base + ".zip");
        for (int i = 2; destino.exists(); i++) destino = new File(dir, base + "-" + i + ".zip");
        File tmp = new File(dir, destino.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                Respaldo.escribir(out, this, false);
                out.flush();
                out.getFD().sync();
            }
            if (!tmp.renameTo(destino)) throw new IOException("No se pudo guardar la copia.");
        } finally {
            if (tmp.exists()) tmp.delete();
        }
        podarCopiasAutomaticas();
        return destino;
    }

    /** Las copias que hace la app sola (antes de borrar o restaurar) se limitan a las más recientes. */
    private void podarCopiasAutomaticas() {
        File[] fs = carpetaCopias().listFiles();
        List<File> auto = new ArrayList<File>();
        for (int i = 0; fs != null && i < fs.length; i++)
            if (fs[i].isFile() && fs[i].getName().startsWith("antes-de-") && fs[i].getName().endsWith(".zip")) auto.add(fs[i]);
        Collections.sort(auto, new java.util.Comparator<File>() {
            @Override public int compare(File a, File c) { return Long.compare(c.lastModified(), a.lastModified()); }
        });
        for (int i = MAX_COPIAS_AUTOMATICAS; i < auto.size(); i++) auto.get(i).delete();
    }

    private JSONArray listarCopias() throws Exception {
        File[] fs = carpetaCopias().listFiles();
        List<File> zips = new ArrayList<File>();
        for (int i = 0; fs != null && i < fs.length; i++)
            if (fs[i].isFile() && NOMBRE_COPIA.matcher(fs[i].getName()).matches()) zips.add(fs[i]);
        Collections.sort(zips, new java.util.Comparator<File>() {
            @Override public int compare(File a, File c) { return Long.compare(c.lastModified(), a.lastModified()); }
        });
        JSONArray r = new JSONArray();
        for (File f : zips) {
            long creado = f.lastModified();
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(f)) {
                java.util.zip.ZipEntry e = z.getEntry("manifest.json");
                if (e != null && e.getSize() < (1 << 20)) {
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    java.io.InputStream in = z.getInputStream(e);
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                    in.close();
                    creado = new JSONObject(new String(o.toByteArray(), StandardCharsets.UTF_8)).optLong("creado", creado);
                }
            } catch (Exception ex) {
                // se lista igualmente; al restaurar se informará si está dañada
            }
            r.put(new JSONObject().put("nombre", f.getName()).put("bytes", f.length()).put("creado", creado)
                    .put("automatica", f.getName().startsWith("antes-de-")));
        }
        return r;
    }

    /** Escribe un respaldo completo (opcionalmente con imágenes y videos). Lo usa la app para «exportar». */
    public JSONObject exportarRespaldo(OutputStream out, boolean incluirMedia) throws Exception {
        return Respaldo.escribir(out, this, incluirMedia);
    }

    /** Entradas de reflexiones para exportar (null = todas). */
    synchronized List<Exportador.Entrada> entradasExportacion(Set<Long> ids) throws Exception {
        return Exportador.entradas(cargar(), ids);
    }

    /* ---------- restaurar ---------- */

    public synchronized void descartarPendiente() {
        if (pendiente != null && pendienteTemporal && pendiente.archivo != null) pendiente.archivo.delete();
        pendiente = null;
        pendienteTemporal = false;
    }

    /** Lee y valida un respaldo y devuelve qué pasaría con cada modo de restauración, sin cambiar nada. */
    public synchronized JSONObject previsualizarArchivo(File f, boolean temporal) throws Exception {
        descartarPendiente();
        try {
            Respaldo.Paquete p = Respaldo.inspeccionar(f, true);
            pendiente = p;
            pendienteTemporal = temporal;
            return informe(p);
        } catch (IOException e) {
            if (temporal) f.delete();
            return error(e.getMessage() == null ? "No se pudo leer el respaldo." : e.getMessage());
        }
    }

    private static JSONObject seccion(String clave, String nombre, int copia, int nuevos, int existentes, int actual) throws Exception {
        return new JSONObject().put("clave", clave).put("nombre", nombre).put("copia", copia)
                .put("nuevos", nuevos).put("existentes", existentes).put("actual", actual);
    }

    private Set<String> archivosQueExistiran(Respaldo.Paquete p) {
        Set<String> r = new HashSet<String>(listarMedia());
        r.addAll(p.media);
        return r;
    }

    private JSONObject informe(Respaldo.Paquete p) throws Exception {
        JSONObject d = cargar();
        JSONObject trabajo = new JSONObject(d.toString());
        JSONObject combinar = fusionar(trabajo, p, archivosQueExistiran(p));
        JSONArray rep = new JSONArray();
        for (String[] s : SECCIONES) {
            int copia = p.datos.getJSONArray(s[0]).length();
            rep.put(seccion(s[0], s[1], copia, copia, 0, d.getJSONArray(s[0]).length()));
        }
        List<String> nuevos = new ArrayList<String>();
        for (String n : p.media) if (!new File(media, n).exists()) nuevos.add(n);
        return ok().put("formato", p.zip ? "zip" : "json").put("creado", p.creado).put("esquemaOriginal", p.esquemaOriginal)
                .put("bytes", p.bytesArchivo).put("avisos", new JSONArray(p.avisos))
                .put("media", new JSONObject().put("copia", p.media.size()).put("nuevos", nuevos.size())
                        .put("existentes", p.media.size() - nuevos.size()).put("bytes", p.bytesMedia))
                .put("combinar", combinar).put("reemplazar", new JSONObject().put("secciones", rep)
                        .put("perfil", p.datos.getJSONObject("perfil").optString("nombre", "").isEmpty() ? "" : "reemplazado"));
    }

    private static int[] unir(JSONArray destino, JSONArray origen, String alterna, Map<Long, Long> remapColeccion,
                              Set<Long> coleccionesValidas) throws Exception {
        Set<Long> ids = Esquema.ids(destino);
        Set<String> claves = new HashSet<String>();
        for (int i = 0; alterna != null && i < destino.length(); i++) claves.add(claveAlterna(alterna, destino.getJSONObject(i)));
        int nuevos = 0, existentes = 0;
        for (int i = 0; i < origen.length(); i++) {
            JSONObject x = origen.getJSONObject(i);
            long id = x.optLong("id");
            String k = alterna == null ? null : claveAlterna(alterna, x);
            if ((id > 0 && ids.contains(id)) || (k != null && claves.contains(k))) { existentes++; continue; }
            JSONObject copia = new JSONObject(x.toString());
            if (remapColeccion != null && copia.optLong("coleccionId") != 0) {
                Long m = remapColeccion.get(copia.optLong("coleccionId"));
                copia.put("coleccionId", m != null && coleccionesValidas.contains(m) ? m : 0);
            }
            destino.put(copia);
            ids.add(id);
            if (k != null) claves.add(k);
            nuevos++;
        }
        return new int[]{nuevos, existentes};
    }

    private static String claveAlterna(String tipo, JSONObject x) {
        if (tipo.equals("reflexion")) return x.optLong("ts") + "|" + x.optString("texto");
        return norm(x.optString("texto")) + "|" + norm(x.optString("autor"));
    }

    private static JSONArray ordenadoPorInicio(JSONArray a, int max) throws Exception {
        List<JSONObject> l = new ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) l.add(a.getJSONObject(i));
        Collections.sort(l, new java.util.Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) { return Long.compare(y.optLong("inicio"), x.optLong("inicio")); }
        });
        JSONArray r = new JSONArray();
        for (int i = 0; i < l.size() && i < max; i++) r.put(l.get(i));
        return r;
    }

    /**
     * «Combinar»: añade a {@code destino} lo que la copia tiene y falta (por identificador, o por contenido en
     * reflexiones y frases), sin tocar lo que ya existe. Devuelve el informe de lo añadido y lo omitido.
     */
    private JSONObject fusionar(JSONObject destino, Respaldo.Paquete p, Set<String> existiran) throws Exception {
        JSONObject o = p.datos;
        JSONArray secciones = new JSONArray();
        long ahora = System.currentTimeMillis();

        // colecciones: se reutilizan las que ya existen con el mismo identificador o nombre
        Map<Long, Long> mapa = new HashMap<Long, Long>();
        JSONArray cd = destino.getJSONArray("colecciones"), co = o.getJSONArray("colecciones");
        int cn = 0, ce = 0, cActual = cd.length();
        for (int i = 0; i < co.length(); i++) {
            JSONObject c = co.getJSONObject(i);
            long hallado = 0;
            for (int j = 0; j < cd.length() && hallado == 0; j++) if (cd.getJSONObject(j).optLong("id") == c.optLong("id")) hallado = c.optLong("id");
            for (int j = 0; j < cd.length() && hallado == 0; j++)
                if (norm(cd.getJSONObject(j).optString("nombre")).equals(norm(c.optString("nombre")))) hallado = cd.getJSONObject(j).optLong("id");
            if (hallado != 0) { mapa.put(c.optLong("id"), hallado); ce++; }
            else { cd.put(new JSONObject(c.toString())); mapa.put(c.optLong("id"), c.optLong("id")); cn++; }
        }
        Set<Long> validas = Esquema.ids(cd);

        int[] r;
        int antes;
        for (String[] s : SECCIONES) {
            String k = s[0];
            if (k.equals("colecciones")) { secciones.put(seccion(k, s[1], co.length(), cn, ce, cActual)); continue; }
            JSONArray dst = destino.getJSONArray(k), src = o.getJSONArray(k);
            antes = dst.length();
            int vencidos = 0;
            if (k.equals("programas")) { // los de una sola vez que ya pasaron no se recuperan
                JSONArray vigentes = new JSONArray();
                for (int i = 0; i < src.length(); i++) {
                    JSONObject x = src.getJSONObject(i);
                    if (proximo(x, ahora) >= 0) vigentes.put(x); else vencidos++;
                }
                src = vigentes;
            }
            r = unir(dst, src, k.equals("reflexiones") ? "reflexion" : (k.equals("frases") ? "frase" : null),
                    k.equals("frases") ? mapa : null, validas);
            if (k.equals("historial")) destino.put(k, ordenadoPorInicio(dst, MAX_HISTORIAL));
            else if (k.equals("concentraciones")) destino.put(k, ordenadoPorInicio(dst, 2000));
            JSONObject sec = seccion(k, s[1], o.getJSONArray(k).length(), r[0], r[1], antes);
            if (vencidos > 0) sec.put("omitidos", vencidos);
            secciones.put(sec);
        }

        // metadatos de imágenes: solo si el archivo existe (o llega con la copia)
        JSONArray id = destino.getJSONArray("imagenes"), io = o.getJSONArray("imagenes");
        Set<String> yaHay = new HashSet<String>();
        for (int i = 0; i < id.length(); i++) yaHay.add(id.getJSONObject(i).optString("archivo"));
        int in = 0, ie = 0, isin = 0;
        for (int i = 0; i < io.length(); i++) {
            JSONObject x = io.getJSONObject(i);
            String a = x.optString("archivo");
            if (yaHay.contains(a)) { ie++; continue; }
            if (!existiran.contains(a)) { isin++; continue; }
            JSONObject copia = new JSONObject(x.toString());
            Long m = mapa.get(copia.optLong("coleccionId"));
            copia.put("coleccionId", m != null && validas.contains(m) ? m : 0);
            id.put(copia);
            in++;
        }
        for (String lista : new String[]{"categorias", "etiquetas"}) {
            JSONArray dst = destino.getJSONArray(lista), src = o.getJSONArray(lista);
            Set<String> vistos = new HashSet<String>();
            for (int i = 0; i < dst.length(); i++) vistos.add(norm(dst.optString(i)));
            for (int i = 0; i < src.length(); i++) if (vistos.add(norm(src.optString(i)))) dst.put(src.optString(i));
        }
        String perfil = "conservado";
        JSONObject pd = destino.getJSONObject("perfil"), po = o.getJSONObject("perfil");
        if (pd.optString("nombre").isEmpty() && pd.optString("foto").isEmpty() && !po.optString("nombre").isEmpty()) {
            pd.put("nombre", po.optString("nombre")).put("descripcion", po.optString("descripcion"));
            if (pd.optLong("creado") == 0) pd.put("creado", po.optLong("creado"));
            perfil = "tomado";
        }
        Esquema.migrar(destino); // repara vínculos entre elementos
        return new JSONObject().put("secciones", secciones).put("perfil", perfil)
                .put("imagenesMetadatos", new JSONObject().put("nuevos", in).put("existentes", ie).put("sinArchivo", isin));
    }

    /**
     * Aplica el respaldo pendiente. Todo o nada: los archivos se extraen primero y, si algo falla, se deshacen y los
     * datos no se tocan. Antes se guarda (opcionalmente) una copia local de los datos actuales.
     */
    public JSONObject aplicarPendiente(String modo, boolean copiaAntes) throws Exception {
        Respaldo.Paquete p;
        Set<String> existiran;
        List<String> mediaNuevos = new ArrayList<String>();
        synchronized (this) {
            p = pendiente;
            if (p == null || !p.archivo.isFile()) return error("No hay un respaldo listo. Elígelo de nuevo.");
            if (!"combinar".equals(modo) && !"reemplazar".equals(modo)) return error("Elige cómo restaurar.");
            JSONObject d = cargar();
            if (vencer(d)) guardar(d);
            if (d.optJSONObject("sesion") != null) return error("Termina primero el bloqueo activo para poder restaurar.");
            if (d.optJSONObject("foco") != null) return error("Termina primero la sesión de concentración en curso para poder restaurar.");
            existiran = archivosQueExistiran(p);
            for (String n : p.media) if (!new File(media, n).exists()) mediaNuevos.add(n);
        }
        if (p.bytesMedia > 0 && raiz.getUsableSpace() < p.bytesMedia + (20L << 20))
            return error("No hay espacio suficiente en el teléfono para restaurar las imágenes y videos.");

        // 1) archivos (fuera del bloqueo de datos: pueden ser grandes)
        List<File> creados = new ArrayList<File>();
        Map<String, File> destinos = new LinkedHashMap<String, File>();
        media.mkdirs();
        for (String n : mediaNuevos) destinos.put("media/" + n, new File(media, n));
        String fotoNueva = "";
        boolean quiereFoto = !p.foto.isEmpty();
        if (quiereFoto) {
            String ext = p.foto.substring(p.foto.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            fotoNueva = "foto-" + System.currentTimeMillis() + ext;
            carpetaPerfil().mkdirs();
            destinos.put("perfil/" + p.foto, new File(carpetaPerfil(), fotoNueva));
        }
        try {
            Respaldo.extraer(p, destinos, creados);
        } catch (IOException e) {
            for (File f : creados) f.delete();
            return error(e.getMessage());
        }

        // 2) datos
        JSONObject informe;
        String nombreCopia = null;
        synchronized (this) {
            try {
                JSONObject d = cargar();
                if (d.optJSONObject("sesion") != null || d.optJSONObject("foco") != null)
                    throw new IOException("Empezó un bloqueo o una sesión mientras se preparaba la restauración. No se cambió nada.");
                if (copiaAntes) nombreCopia = crearCopiaLocal("antes-de-restaurar").getName();
                JSONObject trabajo;
                if (modo.equals("combinar")) {
                    trabajo = new JSONObject(d.toString());
                    informe = fusionar(trabajo, p, existiran);
                    if (quiereFoto && "tomado".equals(informe.optString("perfil"))) trabajo.getJSONObject("perfil").put("foto", fotoNueva);
                } else {
                    trabajo = new JSONObject(p.datos.toString());
                    JSONArray ps = trabajo.getJSONArray("programas"), vigentes = new JSONArray();
                    long ahora = System.currentTimeMillis();
                    for (int i = 0; i < ps.length(); i++) if (proximo(ps.getJSONObject(i), ahora) >= 0) vigentes.put(ps.getJSONObject(i));
                    trabajo.put("programas", vigentes);
                    JSONArray im = trabajo.getJSONArray("imagenes"), buenas = new JSONArray();
                    for (int i = 0; i < im.length(); i++) if (existiran.contains(im.getJSONObject(i).optString("archivo"))) buenas.put(im.getJSONObject(i));
                    trabajo.put("imagenes", buenas);
                    trabajo.getJSONObject("perfil").put("foto", quiereFoto ? fotoNueva : "");
                    Esquema.migrar(trabajo);
                    informe = new JSONObject().put("secciones", new JSONArray());
                }
                guardar(trabajo);
                String fotoFinal = trabajo.getJSONObject("perfil").optString("foto");
                File[] fs = carpetaPerfil().listFiles(); // solo queda la foto vigente
                for (int i = 0; fs != null && i < fs.length; i++) if (!fs[i].getName().equals(fotoFinal)) fs[i].delete();
            } catch (Exception e) {
                for (File f : creados) f.delete();
                cache = null;
                return error(e.getMessage() == null ? String.valueOf(e) : e.getMessage());
            }
            descartarPendiente();
        }
        salida.reprogramar();
        salida.vigilar();
        return ok().put("modo", modo).put("informe", informe).put("archivosNuevos", mediaNuevos.size())
                .put("copia", nombreCopia == null ? JSONObject.NULL : nombreCopia);
    }
}
