package com.bloqueo.reflexion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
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
        void reprogramar();
    }

    private static final Pattern MEDIA = Pattern.compile(
            ".*\\.(jpe?g|png|gif|webp|avif|bmp|mp4|webm|mkv|mov|3gp|m4v)$", Pattern.CASE_INSENSITIVE);

    private final File media;
    private final File db;
    private final Salida salida;
    private int contador = 0;

    public Logica(File dir, Salida salida) {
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
        String s = t == null ? "" : t.trim();
        return s.isEmpty() ? 0 : s.split("\\s+").length;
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
        FileOutputStream o = new FileOutputStream(t);
        try {
            o.write(s.getBytes(StandardCharsets.UTF_8));
        } finally {
            o.close();
        }
        if (!t.renameTo(f)) {
            f.delete();
            t.renameTo(f);
        }
    }

    /* ---------- datos ---------- */

    private synchronized JSONObject cargar() throws Exception {
        JSONObject d = new JSONObject();
        if (db.exists()) {
            try {
                d = new JSONObject(leer(db));
            } catch (Exception e) {
                d = new JSONObject();
            }
        }
        for (String k : new String[]{"programas", "reflexiones", "historial"}) {
            if (!d.has(k)) d.put(k, new JSONArray());
        }
        return d;
    }

    private synchronized void guardar(JSONObject d) throws Exception {
        escribir(db, d.toString());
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
        insertar(d, "historial", e, 300);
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

    /** Si un bloqueo por tiempo ya terminó, lo cierra. Devuelve true si cambió algo. */
    private boolean vencer(JSONObject d) throws Exception {
        JSONObject s = d.optJSONObject("sesion");
        if (s != null && "tiempo".equals(s.optString("tipo")) && System.currentTimeMillis() >= s.optLong("fin")) {
            terminar(d, "completado");
            return true;
        }
        return false;
    }

    private void terminar(JSONObject d, String estado) throws Exception {
        JSONObject s = d.optJSONObject("sesion");
        if (s == null) return;
        JSONObject det = new JSONObject();
        if ("tiempo".equals(s.optString("tipo"))) det.put("etiqueta", s.optString("etiqueta"));
        else det.put("palabras", s.optInt("palabras"));
        registrar(d, s.optString("tipo", "reflexion"), s.optLong("inicio"), System.currentTimeMillis(), estado, det);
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
        JSONObject d = cargar();
        if (vencer(d)) guardar(d);
        JSONObject r = new JSONObject();

        if (modo.equals("notificacion")) {
            String msg = p.optString("mensaje", "").trim();
            if (msg.isEmpty()) return r.put("ok", false).put("error", "Escribe el mensaje.");
            boolean ok = salida.notificar(msg);
            long ahora = System.currentTimeMillis();
            registrar(d, "notificacion", ahora, ahora, ok ? "completado" : "error", new JSONObject().put("mensaje", msg));
            guardar(d);
            if (!ok) return r.put("ok", false).put("error", "No se pudo mostrar la notificación. Revisa el permiso de notificaciones.");
            return r.put("ok", true);
        }

        if (d.optJSONObject("sesion") != null) return r.put("ok", false).put("error", "Ya hay un bloqueo activo.");

        long ahora = System.currentTimeMillis();
        JSONObject s = new JSONObject();
        s.put("tipo", modo);
        s.put("inicio", ahora);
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
            s.put("palabras", pal <= 0 ? 50 : pal);
        }

        d.put("sesion", s);
        guardar(d);
        salida.lanzarBloqueo();
        return r.put("ok", true);
    }

    /* ---------- programados ---------- */

    /** Próximo momento en que debe sonar un programado, o -1 si ya no hay próximo. */
    static long proximo(JSONObject p, long ahora) {
        try {
            int m = minutos(p.optString("hora", "00:00"));
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(ahora);
            if (p.optBoolean("diario")) {
                c.set(Calendar.HOUR_OF_DAY, m / 60);
                c.set(Calendar.MINUTE, m % 60);
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                if (c.getTimeInMillis() <= ahora) c.add(Calendar.DAY_OF_YEAR, 1);
                if (fecha(c).equals(p.optString("ultimo", ""))) c.add(Calendar.DAY_OF_YEAR, 1);
                return c.getTimeInMillis();
            }
            String[] f = p.optString("fecha", "").split("-");
            c.set(Integer.parseInt(f[0]), Integer.parseInt(f[1]) - 1, Integer.parseInt(f[2]), m / 60, m % 60, 0);
            c.set(Calendar.MILLISECOND, 0);
            return c.getTimeInMillis() > ahora ? c.getTimeInMillis() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** Pares {id, momento} para programar las alarmas. Descarta los de un solo día que ya pasaron. */
    public synchronized List<long[]> alarmas() throws Exception {
        JSONObject d = cargar();
        JSONArray ps = d.getJSONArray("programas");
        JSONArray vivos = new JSONArray();
        List<long[]> r = new ArrayList<long[]>();
        long ahora = System.currentTimeMillis();
        for (int i = 0; i < ps.length(); i++) {
            JSONObject p = ps.getJSONObject(i);
            long t = proximo(p, ahora);
            if (t < 0) continue;
            vivos.put(p);
            r.add(new long[]{p.optLong("id"), t});
        }
        if (vivos.length() != ps.length()) {
            d.put("programas", vivos);
            guardar(d);
        }
        return r;
    }

    /** Se llama cuando suena la alarma de un programado. */
    public synchronized void disparar(String id) throws Exception {
        JSONObject d = cargar();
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
        iniciar(p);
    }

    /* ---------- API que usan las páginas ---------- */

    public synchronized String api(String metodo, String url, String cuerpo) {
        try {
            JSONObject b = (cuerpo == null || cuerpo.trim().isEmpty()) ? new JSONObject() : new JSONObject(cuerpo);
            return String.valueOf(rutear(metodo, url, b));
        } catch (Exception e) {
            return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e)) + "}";
        }
    }

    private static JSONObject ok() throws Exception {
        return new JSONObject().put("ok", true);
    }

    private Object rutear(String metodo, String url, JSONObject b) throws Exception {
        String ruta = url;
        int q = ruta.indexOf('?');
        if (q >= 0) ruta = ruta.substring(0, q);
        JSONObject d = cargar();
        if (vencer(d)) guardar(d);

        if (ruta.equals("/api/media")) return new JSONArray(listarMedia());
        if (ruta.startsWith("/api/media/") && metodo.equals("DELETE")) {
            String n = URLDecoder.decode(ruta.substring("/api/media/".length()), "UTF-8");
            new File(media, new File(n).getName()).delete();
            return ok();
        }

        if (ruta.equals("/api/programas")) {
            if (metodo.equals("GET")) return d.getJSONArray("programas");
            JSONObject x = new JSONObject();
            x.put("id", System.currentTimeMillis());
            x.put("modo", b.optString("modo", "reflexion"));
            x.put("hora", b.optString("hora", ""));
            x.put("fecha", b.optString("fecha", ""));
            x.put("diario", b.optBoolean("diario"));
            x.put("palabras", b.optInt("palabras", 50));
            x.put("hasta", b.optString("hasta", ""));
            x.put("minutos", b.optInt("minutos", 0));
            x.put("mensaje", b.optString("mensaje", "").trim());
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

        if (ruta.equals("/api/reflexiones")) return d.getJSONArray("reflexiones");
        if (ruta.startsWith("/api/reflexiones/") && metodo.equals("DELETE")) {
            d.put("reflexiones", sin(d.getJSONArray("reflexiones"), ruta.substring("/api/reflexiones/".length())));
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
            return r;
        }

        if (ruta.equals("/api/liberar")) {
            JSONObject e = d.optJSONObject("sesion");
            if (e == null) return ok();
            if ("tiempo".equals(e.optString("tipo"))) {
                return new JSONObject().put("ok", false).put("error", "Este bloqueo termina cuando llegue la hora.");
            }
            String texto = b.optString("texto", "").trim();
            int min = e.optInt("palabras", 1);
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
}
