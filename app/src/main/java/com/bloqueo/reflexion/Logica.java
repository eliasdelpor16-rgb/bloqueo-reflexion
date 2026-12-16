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
        boolean aviso(String titulo, String mensaje, String ruta);
        void reprogramar();
    }

    private static final Pattern MEDIA = Pattern.compile(
            ".*\\.(jpe?g|png|gif|webp|avif|bmp|mp4|webm|mkv|mov|3gp|m4v)$", Pattern.CASE_INSENSITIVE);

    private final File media;
    private final File db;
    private final Salida salida;
    private int contador = 0;
    private JSONObject cache;

    /** Identificador reservado de la alarma que avisa del final de una sesión de concentración. */
    static final long FOCO_ID = 7L;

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
        String valor = t == null ? "" : t.replaceAll("^[\\s\\p{Z}]+|[\\s\\p{Z}]+$", "");
        return valor.isEmpty() ? 0 : valor.split("[\\s\\p{Z}]+").length;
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
        for (String k : new String[]{"programas", "reflexiones", "historial", "objetivos", "concentraciones", "categorias"})
            if (!d.has(k)) d.put(k, new JSONArray());
        cache = d;
        return d;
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

    public synchronized byte[] exportar() throws Exception {
        return cargar().toString(2).getBytes(StandardCharsets.UTF_8);
    }

    public synchronized void importar(byte[] contenido) throws Exception {
        JSONObject nuevo = new JSONObject(new String(contenido, StandardCharsets.UTF_8));
        for (String k : new String[]{"programas", "reflexiones", "historial"}) {
            if (!(nuevo.opt(k) instanceof JSONArray))
                throw new IOException("El respaldo no tiene una estructura válida: " + k);
        }
        // Compatibilidad con respaldos creados antes de incorporar objetivos y concentración.
        for (String k : new String[]{"objetivos", "concentraciones", "categorias"})
            if (!(nuevo.opt(k) instanceof JSONArray)) nuevo.put(k, new JSONArray());
        if (nuevo.has("sesion") && !(nuevo.opt("sesion") instanceof JSONObject))
            throw new IOException("La sesión del respaldo no es válida.");
        guardar(nuevo);
        salida.reprogramar();
        if (nuevo.optJSONObject("sesion") != null) salida.lanzarBloqueo();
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


    private void guardarConcentracion(JSONObject d, long objetivoId, String objetivo, int duracion,
                                      long inicio, long fin, String estado, String nota) throws Exception {
        JSONObject x = new JSONObject();
        x.put("id", System.currentTimeMillis());
        x.put("objetivoId", objetivoId);
        x.put("objetivo", objetivo);
        x.put("duracion", Math.max(1, Math.min(720, duracion)));
        x.put("inicio", inicio);
        x.put("fin", fin);
        x.put("nota", nota);
        x.put("estado", estado);
        insertar(d, "concentraciones", x, 2000);
        registrar(d, "concentracion", inicio, fin, estado, new JSONObject()
                .put("objetivo", objetivo).put("duracion", x.optInt("duracion")).put("objetivoId", objetivoId));
    }

    /** Cierra la sesión de concentración en curso (si la hay) y la anota en el historial. */
    private void cerrarFoco(JSONObject d, String estado, long fin) throws Exception {
        JSONObject f = d.optJSONObject("foco");
        if (f == null) return;
        long inicio = f.optLong("inicio");
        long cierre = Math.max(inicio, Math.min(fin, f.optLong("fin", fin)));
        guardarConcentracion(d, f.optLong("objetivoId", 0), f.optString("objetivo", ""),
                f.optInt("duracion", 25), inicio, cierre, estado, "");
        d.remove("foco");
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

    /** Próximo momento en que debe sonar un programado, o -1 si ya no hay próximo. */
    static long proximo(JSONObject p, long ahora) {
        try {
            int m = minutos(p.optString("hora", "00:00"));
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(ahora);
            if (p.optBoolean("diario")) {
                String[] f = p.optString("fecha", "").split("-");
                if (f.length == 3) c.set(Integer.parseInt(f[0]), Integer.parseInt(f[1]) - 1,
                        Integer.parseInt(f[2]), m / 60, m % 60, 0);
                else c.set(Calendar.HOUR_OF_DAY, m / 60);
                Calendar hoyCal = Calendar.getInstance();
                if (c.get(Calendar.YEAR) < hoyCal.get(Calendar.YEAR)
                        || (c.get(Calendar.YEAR) == hoyCal.get(Calendar.YEAR)
                        && c.get(Calendar.DAY_OF_YEAR) < hoyCal.get(Calendar.DAY_OF_YEAR))) {
                    c.set(Calendar.YEAR, hoyCal.get(Calendar.YEAR));
                    c.set(Calendar.DAY_OF_YEAR, hoyCal.get(Calendar.DAY_OF_YEAR));
                }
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
            long objetivo = c.getTimeInMillis();
            if (objetivo > ahora) return objetivo;
            long creado = p.optLong("id", ahora);
            if (creado < objetivo && ahora - objetivo <= 24L * 60L * 60L * 1000L) return ahora;
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** Pares {id, momento} para programar alarmas; recupera ejecuciones únicas vencidas hasta 24 h. */
    public synchronized List<long[]> alarmas() throws Exception {
        JSONObject d = cargar();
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
        boolean cambio = vivos.length() != ps.length();
        JSONObject foco = d.optJSONObject("foco");
        if (foco != null) {
            if (foco.optLong("fin") > ahora) {
                r.add(new long[]{FOCO_ID, foco.optLong("fin")});
            } else {
                cerrarFoco(d, "completada", foco.optLong("fin"));
                cambio = true;
            }
        }
        if (cambio) {
            d.put("programas", vivos);
            guardar(d);
        }
        return r;
    }

    /** Se llama cuando suena la alarma de un programado. */
    public synchronized void disparar(String id) throws Exception {
        JSONObject d = cargar();
        if (String.valueOf(FOCO_ID).equals(id)) {
            JSONObject f = d.optJSONObject("foco");
            if (f == null || f.optLong("fin") > System.currentTimeMillis() + 5000) return; // alarma antigua
            String objetivo = f.optString("objetivo", "");
            cerrarFoco(d, "completada", f.optLong("fin"));
            guardar(d);
            salida.aviso("Concentración terminada",
                    objetivo.isEmpty() ? "Tu sesión ha terminado." : "Terminó tu sesión: " + objetivo, "concentracion");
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
        JSONObject resultado = iniciar(p);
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
            x.put("estado", estado); x.put("imagen", b.optString("imagen", ""));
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
        if (ruta.equals("/api/foco/iniciar")) {
            if (d.optJSONObject("foco") != null)
                return new JSONObject().put("ok", false).put("error", "Ya hay una sesión de concentración en curso.");
            String objetivo = b.optString("objetivo", "").trim();
            if (objetivo.isEmpty())
                return new JSONObject().put("ok", false).put("error", "Escribe el propósito de la sesión.");
            int duracion = Math.max(1, Math.min(720, b.optInt("duracion", 25)));
            boolean bloquear = b.optBoolean("bloquear");
            if (bloquear) {
                JSONObject r = iniciar(new JSONObject().put("modo", "tiempo").put("minutos", duracion));
                if (!r.optBoolean("ok")) return r;
            }
            long ahora = System.currentTimeMillis();
            JSONObject f = new JSONObject();
            f.put("inicio", ahora);
            f.put("fin", ahora + duracion * 60000L);
            f.put("duracion", duracion);
            f.put("objetivo", objetivo);
            f.put("objetivoId", b.optLong("objetivoId", 0));
            f.put("bloquear", bloquear);
            d.put("foco", f);
            guardar(d);
            salida.reprogramar();
            return ok();
        }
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
            return ok().put("sesion", true).put("estado", completa ? "completada" : "interrumpida");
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
            new File(media, new File(n).getName()).delete();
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
            x.put("titulo",b.optString("titulo","")); x.put("categoria",b.optString("categoria","Personal")); x.put("etiquetas",b.optJSONArray("etiquetas")==null?new JSONArray():b.optJSONArray("etiquetas")); x.put("favorita",b.optBoolean("favorita",false)); x.put("objetivoId",b.optLong("objetivoId",0));
            a.put(x); guardar(d); return ok().put("id",x.optLong("id"));
        }
        if (ruta.startsWith("/api/reflexiones/") && metodo.equals("PUT")) {
            String id=ruta.substring("/api/reflexiones/".length()); JSONArray a=d.getJSONArray("reflexiones"), n=new JSONArray(); boolean found=false;
            for(int i=0;i<a.length();i++){JSONObject old=a.getJSONObject(i); if(String.valueOf(old.optLong("id")).equals(id)){JSONObject x=new JSONObject(old.toString()); if(b.has("texto")){String t=b.optString("texto").trim();x.put("texto",t);x.put("palabras",contar(t));} if(b.has("titulo"))x.put("titulo",b.optString("titulo")); if(b.has("categoria"))x.put("categoria",b.optString("categoria")); if(b.has("etiquetas"))x.put("etiquetas",b.optJSONArray("etiquetas")); if(b.has("favorita"))x.put("favorita",b.optBoolean("favorita")); if(b.has("objetivoId"))x.put("objetivoId",b.optLong("objetivoId")); n.put(x);found=true;}else n.put(old);}
            if(!found)return new JSONObject().put("ok",false).put("error","No se encontró la reflexión."); d.put("reflexiones",n); guardar(d); return ok();
        }
        if (ruta.startsWith("/api/reflexiones/") && metodo.equals("DELETE")) {
            d.put("reflexiones", sin(d.getJSONArray("reflexiones"), ruta.substring("/api/reflexiones/".length()))); guardar(d); return ok();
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
}
