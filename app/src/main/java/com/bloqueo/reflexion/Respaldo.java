package com.bloqueo.reflexion;

import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Copias de seguridad.
 *
 * Formato (.zip):
 *   manifest.json   app, formato, esquema, fecha, suma SHA-256 de data.json, conteos
 *   data.json       todos los datos (sin la sesión de bloqueo en curso, que no tiene sentido restaurar)
 *   perfil/…        foto de perfil (si hay)
 *   media/…         imágenes y videos (opcional)
 * También se acepta el .json de las versiones anteriores (solo datos).
 *
 * El archivo NO está cifrado: contiene tus reflexiones tal cual.
 */
final class Respaldo {
    static final String APP = "com.bloqueo.reflexion";
    static final int FORMATO = 1;
    static final long MAX_DATOS = 64L << 20;
    static final int MAX_ENTRADAS = 50000;
    private static final Pattern FOTO = Pattern.compile(".*\\.(jpe?g|png|webp)$", Pattern.CASE_INSENSITIVE);

    private Respaldo() {
    }

    /** Un respaldo ya leído y validado, a la espera de ser restaurado. */
    static final class Paquete {
        File archivo;
        boolean zip;
        JSONObject manifest;          // null en el .json antiguo
        JSONObject datos;             // ya migrado a la versión actual
        int esquemaOriginal;
        long creado;
        long bytesArchivo;
        List<String> media = new ArrayList<String>();
        long bytesMedia;
        String foto = "";             // nombre dentro de perfil/
        List<String> avisos = new ArrayList<String>();
    }

    /* ======================= escribir ======================= */

    /** Escribe un respaldo ZIP completo en {@code destino} (no lo cierra). Devuelve el manifest. */
    static JSONObject escribir(OutputStream destino, Logica lg, boolean incluirMedia) throws Exception {
        JSONObject datosObj = lg.datosParaRespaldo();
        byte[] datos = datosObj.toString().getBytes(StandardCharsets.UTF_8);
        List<String> media = new ArrayList<String>();
        if (incluirMedia) {
            for (String n : lg.listarMedia()) if (new File(lg.carpetaMedia(), n).isFile()) media.add(n);
        }
        File foto = lg.archivoFoto();
        JSONObject conteos = new JSONObject();
        for (Map.Entry<String, Integer> e : Esquema.conteos(datosObj).entrySet()) conteos.put(e.getKey(), e.getValue());
        JSONObject manifest = new JSONObject()
                .put("app", APP).put("formato", FORMATO).put("esquema", Esquema.VERSION)
                .put("creado", System.currentTimeMillis()).put("sha256", sha256(datos))
                .put("incluyeMedia", incluirMedia).put("archivosMedia", media.size())
                .put("conteos", conteos);

        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(destino, 65536));
        z.setLevel(6);
        poner(z, "manifest.json", manifest.toString(2).getBytes(StandardCharsets.UTF_8));
        poner(z, "data.json", datos);
        if (foto != null && foto.isFile()) copiarArchivo(z, "perfil/" + foto.getName(), foto);
        for (String n : media) copiarArchivo(z, "media/" + n, new File(lg.carpetaMedia(), n));
        z.finish();
        z.flush();
        return manifest;
    }

    private static void poner(ZipOutputStream z, String nombre, byte[] bytes) throws IOException {
        z.putNextEntry(new ZipEntry(nombre));
        z.write(bytes);
        z.closeEntry();
    }

    private static void copiarArchivo(ZipOutputStream z, String nombre, File f) throws IOException {
        z.putNextEntry(new ZipEntry(nombre));
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
        }
        z.closeEntry();
    }

    static String sha256(byte[] bytes) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : h) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /* ======================= leer y validar ======================= */

    /**
     * Lee y valida un respaldo sin tocar los datos actuales. Con {@code verificarMedia} comprueba también la
     * integridad de cada imagen o video (más lento). Lanza IOException con un mensaje comprensible.
     */
    static Paquete inspeccionar(File f, boolean verificarMedia) throws IOException {
        if (f == null || !f.isFile()) throw new IOException("No se encontró el archivo.");
        if (f.length() == 0) throw new IOException("El archivo está vacío.");
        Paquete p = new Paquete();
        p.archivo = f;
        p.bytesArchivo = f.length();
        byte[] cab = new byte[4];
        int n;
        try (FileInputStream in = new FileInputStream(f)) {
            n = in.read(cab);
        }
        try {
            if (n >= 4 && cab[0] == 'P' && cab[1] == 'K') {
                p.zip = true;
                leerZip(p, verificarMedia);
            } else {
                leerJsonAntiguo(p);
            }
        } catch (org.json.JSONException e) {
            throw new IOException("El archivo está dañado o incompleto: no se pudo leer su contenido.", e);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("No se pudo leer el respaldo: " + e.getMessage(), e);
        }
        return p;
    }

    private static void leerJsonAntiguo(Paquete p) throws Exception {
        byte[] bytes = leerArchivo(p.archivo, MAX_DATOS);
        int i = 0;
        while (i < bytes.length && (bytes[i] == ' ' || bytes[i] == '\n' || bytes[i] == '\r' || bytes[i] == '\t')) i++;
        // BOM UTF-8
        if (i + 2 < bytes.length && (bytes[i] & 0xFF) == 0xEF && (bytes[i + 1] & 0xFF) == 0xBB && (bytes[i + 2] & 0xFF) == 0xBF) i += 3;
        if (i >= bytes.length || bytes[i] != '{')
            throw new IOException("Este archivo no es un respaldo de Bloqueo con reflexión (debe ser .zip o .json).");
        finalizar(p, new JSONObject(new String(bytes, i, bytes.length - i, StandardCharsets.UTF_8)));
        p.avisos.add("Es un respaldo antiguo (solo datos): no incluye imágenes ni videos.");
    }

    private static void leerZip(Paquete p, boolean verificarMedia) throws Exception {
        byte[] datosBytes = null;
        ZipFile z;
        try {
            z = new ZipFile(p.archivo);
        } catch (java.util.zip.ZipException e) {
            throw new IOException("El archivo .zip está dañado o incompleto.", e);
        }
        try {
            int total = 0;
            ZipEntry entradaDatos = null;
            List<ZipEntry> mediaEntradas = new ArrayList<ZipEntry>();
            Enumeration<? extends ZipEntry> en = z.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (++total > MAX_ENTRADAS) throw new IOException("El respaldo contiene demasiados archivos.");
                if (e.isDirectory()) continue;
                String nombre = e.getName();
                if (!rutaSegura(nombre)) throw new IOException("El respaldo contiene rutas no válidas y no se puede usar.");
                if (nombre.equals("manifest.json")) {
                    p.manifest = new JSONObject(new String(leer(z, e, 1L << 20), StandardCharsets.UTF_8));
                } else if (nombre.equals("data.json")) {
                    entradaDatos = e;
                } else if (nombre.startsWith("media/")) {
                    String n = nombre.substring(6);
                    if (!nombreMediaValido(n)) {
                        p.avisos.add("Se ignoró un archivo no admitido: " + n);
                    } else {
                        p.media.add(n);
                        p.bytesMedia += Math.max(0, e.getSize());
                        mediaEntradas.add(e);
                    }
                } else if (nombre.startsWith("perfil/")) {
                    String n = nombre.substring(7);
                    if (Esquema.seguroNombre(n).equals(n) && !n.isEmpty() && FOTO.matcher(n).matches()) p.foto = n;
                }
            }
            if (p.manifest == null) throw new IOException("Falta el manifiesto: este .zip no parece un respaldo de esta app.");
            if (!APP.equals(p.manifest.optString("app"))) throw new IOException("Este respaldo no pertenece a esta app.");
            if (p.manifest.optInt("formato", 0) > FORMATO)
                throw new IOException("Este respaldo fue creado con una versión más nueva de la app. Actualiza la app para usarlo.");
            if (entradaDatos == null) throw new IOException("Falta data.json: la copia está incompleta.");
            datosBytes = leer(z, entradaDatos, MAX_DATOS);
            String esperado = p.manifest.optString("sha256", "");
            if (!esperado.isEmpty() && !esperado.equalsIgnoreCase(sha256(datosBytes)))
                throw new IOException("Los datos de la copia están dañados (la suma de verificación no coincide).");
            if (verificarMedia) {
                for (ZipEntry e : mediaEntradas) copiar(z, e, null, 0);
            }
            p.creado = p.manifest.optLong("creado", 0);
        } finally {
            z.close();
        }
        finalizar(p, new JSONObject(new String(datosBytes, StandardCharsets.UTF_8)));
    }

    /** Valida la estructura de los datos y los lleva a la versión actual. */
    private static void finalizar(Paquete p, JSONObject datos) throws Exception {
        for (String k : new String[]{"reflexiones", "historial", "programas"}) {
            if (!(datos.opt(k) instanceof org.json.JSONArray))
                throw new IOException("El respaldo no tiene la estructura esperada (falta la lista «" + k + "»).");
        }
        for (String k : Esquema.DE_OBJETOS) {
            Object o = datos.opt(k);
            if (o == null) continue;
            if (!(o instanceof org.json.JSONArray)) throw new IOException("La lista «" + k + "» del respaldo no es válida.");
            org.json.JSONArray a = (org.json.JSONArray) o;
            for (int i = 0; i < a.length(); i++)
                if (!(a.opt(i) instanceof JSONObject)) throw new IOException("La lista «" + k + "» contiene elementos que no son válidos.");
        }
        // Un bloqueo en curso de otro momento no se restaura: dejaría el teléfono bloqueado sin sentido.
        datos.remove("sesion");
        datos.remove("foco");
        datos.remove("finPendiente");
        p.esquemaOriginal = Math.max(0, datos.optInt("esquema", 0));
        Esquema.migrar(datos);
        if (p.esquemaOriginal < Esquema.VERSION) p.avisos.add("La copia es de una versión anterior de la app; se actualizará automáticamente.");
        p.datos = datos;
    }

    /* ======================= extraer ======================= */

    /**
     * Extrae las entradas indicadas ({@code entrada → destino}) verificando su integridad. Cada archivo se escribe
     * primero en un temporal. Los archivos terminados se añaden a {@code creados}, para que quien llama pueda
     * deshacer todo si algo falla.
     */
    static void extraer(Paquete p, Map<String, File> destinos, List<File> creados) throws IOException {
        if (destinos.isEmpty()) return;
        ZipFile z = new ZipFile(p.archivo);
        try {
            for (Map.Entry<String, File> d : destinos.entrySet()) {
                ZipEntry e = z.getEntry(d.getKey());
                if (e == null) throw new IOException("Falta «" + d.getKey() + "» dentro de la copia.");
                File destino = d.getValue(), tmp = new File(destino.getPath() + ".tmp");
                try {
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        copiar(z, e, out, 0);
                        out.flush();
                        out.getFD().sync();
                    }
                    if (destino.exists() && !destino.delete()) throw new IOException("No se pudo reemplazar «" + destino.getName() + "».");
                    if (!tmp.renameTo(destino)) throw new IOException("No se pudo guardar «" + destino.getName() + "».");
                    creados.add(destino);
                } finally {
                    if (tmp.exists()) tmp.delete();
                }
            }
        } finally {
            z.close();
        }
    }

    /* ======================= utilidades ======================= */

    static boolean nombreMediaValido(String n) {
        return n != null && !n.isEmpty() && n.length() <= 200 && n.indexOf('/') < 0 && n.indexOf('\\') < 0
                && !n.contains("..") && !n.startsWith(".") && Logica.MEDIA.matcher(n).matches();
    }

    private static boolean rutaSegura(String n) {
        if (n == null || n.isEmpty() || n.length() > 300) return false;
        if (n.startsWith("/") || n.indexOf('\\') >= 0 || n.indexOf('\0') >= 0 || n.indexOf(':') >= 0) return false;
        for (String parte : n.split("/", -1)) if (parte.equals("..")) return false;
        return true;
    }

    private static byte[] leerArchivo(File f, long max) throws IOException {
        if (f.length() > max) throw new IOException("El archivo es demasiado grande para ser un respaldo válido.");
        ByteArrayOutputStream o = new ByteArrayOutputStream((int) Math.min(f.length(), 1 << 20));
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        }
        return o.toByteArray();
    }

    private static byte[] leer(ZipFile z, ZipEntry e, long max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        copiar(z, e, o, max);
        return o.toByteArray();
    }

    /** Copia una entrada comprobando su CRC contra el del directorio central (ZipFile no lo hace solo). */
    private static long copiar(ZipFile z, ZipEntry e, OutputStream out, long max) throws IOException {
        CRC32 crc = new CRC32();
        long total = 0;
        try (InputStream in = z.getInputStream(e)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (max > 0 && total > max) throw new IOException("«" + e.getName() + "» es demasiado grande.");
                crc.update(buf, 0, n);
                if (out != null) out.write(buf, 0, n);
            }
        } catch (java.util.zip.ZipException ex) {
            throw new IOException("«" + e.getName() + "» está dañado dentro de la copia.", ex);
        }
        if (e.getCrc() != -1 && crc.getValue() != e.getCrc())
            throw new IOException("«" + e.getName() + "» está dañado dentro de la copia (suma de verificación incorrecta).");
        return total;
    }

    /** Lista inmutable vacía, para no repetir el tipo. */
    static List<String> nada() {
        return Collections.emptyList();
    }
}
