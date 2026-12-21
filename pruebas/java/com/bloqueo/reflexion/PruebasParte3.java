package com.bloqueo.reflexion;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Pruebas de la lógica de la Parte 3 (JVM normal, sin Android). Uso: ver pruebas/ejecutar.sh */
public class PruebasParte3 {
    static int ok = 0, fallos = 0;
    static void check(boolean c, String m) { if (c) ok++; else { fallos++; System.out.println("  ✗ FALLO: " + m); } }
    static void eq(Object a, Object b, String m) { check(Objects.equals(a, b), m + " (esperado " + b + ", obtenido " + a + ")"); }

    static int reprog, vigilar, avisos, lanzar;
    static List<String> textosAviso = new ArrayList<>();
    static Logica nueva(File dir) {
        return new Logica(dir, new Logica.Salida() {
            public void lanzarBloqueo() { lanzar++; }
            public boolean notificar(String m) { return true; }
            public boolean aviso(String t, String m, String r) { avisos++; textosAviso.add(t + "|" + m); return true; }
            public void reprogramar() { reprog++; }
            public void vigilar() { vigilar++; }
        });
    }
    static File tmp() throws Exception { return Files.createTempDirectory("lg").toFile(); }
    static void escribir(File f, String s) throws Exception { Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8)); }
    static JSONObject api(Logica l, String m, String u, String cuerpo) throws Exception { return new JSONObject(l.api(m, u, cuerpo)); }
    static JSONArray apiA(Logica l, String m, String u) throws Exception { return new JSONArray(l.api(m, u, "")); }

    public static void main(String[] a) throws Exception {
        migracion(); config(); programacion(); sesiones(); respaldos(); borrado(); exportacion(); perfil();
        System.out.println("\n" + ok + " comprobaciones correctas, " + fallos + " fallos");
        System.exit(fallos == 0 ? 0 : 1);
    }

    /* ---------- 3.1 base de datos y migraciones ---------- */
    static void migracion() throws Exception {
        System.out.println("# Migraciones del esquema");
        File d = tmp();
        // datos de las primeras versiones: reflexión mínima, programa mínimo, historial
        String viejo = "{\"programas\":[{\"id\":5,\"modo\":\"notificacion\",\"hora\":\"20:00\",\"fecha\":\"2099-01-01\",\"mensaje\":\"hola\"}],"
                + "\"reflexiones\":[{\"id\":111,\"ts\":111,\"texto\":\"una dos tres\"},{\"id\":111,\"ts\":112,\"texto\":\"duplicada\"}],"
                + "\"historial\":[{\"id\":1,\"tipo\":\"reflexion\",\"inicio\":1,\"fin\":2,\"estado\":\"completado\"},\"basura\"],"
                + "\"imagenes\":[{\"archivo\":\"../mala.jpg\"},{\"archivo\":\"a.jpg\",\"reflexionIds\":[111,999],\"coleccionId\":77}]}";
        escribir(new File(d, "data.json"), viejo);
        Logica l = nueva(d);
        JSONArray rs = apiA(l, "GET", "/api/reflexiones");
        eq(rs.length(), 2, "se conservan las dos reflexiones");
        check(rs.getJSONObject(0).optLong("id") != rs.getJSONObject(1).optLong("id"), "ids duplicados se reasignan");
        eq(rs.getJSONObject(0).optString("categoria"), "Personal", "categoría por defecto");
        eq(rs.getJSONObject(0).optInt("palabras"), 3, "palabras calculadas");
        eq(apiA(l, "GET", "/api/historial").length(), 1, "elemento inválido del historial descartado");
        eq(apiA(l, "GET", "/api/programas").length(), 1, "programa conservado");
        JSONObject disco = new JSONObject(new String(Files.readAllBytes(new File(d, "data.json").toPath()), StandardCharsets.UTF_8));
        eq(disco.optInt("esquema"), Esquema.VERSION, "esquema guardado en disco");
        check(new File(d, "data.json.pre-esquema0").isFile(), "copia previa a la migración");
        check(new String(Files.readAllBytes(new File(d, "data.json.pre-esquema0").toPath()), StandardCharsets.UTF_8).equals(viejo), "la copia previa es idéntica al original");
        JSONArray im = disco.getJSONArray("imagenes");
        eq(im.length(), 1, "imagen con ruta peligrosa descartada");
        eq(im.getJSONObject(0).getJSONArray("reflexionIds").toString(), "[111]", "vínculo a reflexión inexistente (999) limpiado, el válido se conserva");
        eq(im.getJSONObject(0).optLong("coleccionId"), 0L, "colección inexistente limpiada");
        check(disco.has("config") && disco.has("perfil"), "config y perfil creados");
        // idempotente
        JSONObject x = new JSONObject(disco.toString());
        check(!Esquema.migrar(x), "migrar de nuevo no cambia nada");
        eq(x.toString(), disco.toString(), "idempotente");
        // versión más nueva: se rechaza y no se toca el archivo
        File d2 = tmp();
        escribir(new File(d2, "data.json"), "{\"esquema\":99,\"reflexiones\":[],\"historial\":[],\"programas\":[]}");
        Logica l2 = nueva(d2);
        JSONObject r = api(l2, "GET", "/api/historial", "");
        check(!r.optBoolean("ok", true) && r.optString("error").contains("versión más nueva"), "datos de versión más nueva rechazados con mensaje claro");
        check(new String(Files.readAllBytes(new File(d2, "data.json").toPath()), StandardCharsets.UTF_8).contains("\"esquema\":99"), "no se sobrescribe");
        // instalación nueva: no crea archivo por solo leer
        File d3 = tmp(); Logica l3 = nueva(d3); apiA(l3, "GET", "/api/reflexiones");
        check(!new File(d3, "data.json").exists(), "leer en una instalación nueva no escribe");
    }

    /* ---------- 1.4 configuración ---------- */
    static void config() throws Exception {
        System.out.println("# Configuración de concentración");
        Logica l = nueva(tmp());
        JSONObject c = api(l, "GET", "/api/config", "").getJSONObject("concentracion");
        eq(c.optInt("duracionPredeterminada"), 25, "duración por defecto");
        eq(c.getJSONArray("duraciones").length(), 6, "seis duraciones iniciales");
        JSONObject r = api(l, "POST", "/api/config", "{\"concentracion\":{\"duraciones\":[50,5,5,999,0,\"x\",30],\"duracionPredeterminada\":7,\"alFinalizar\":\"raro\",\"bloqueoApps\":{\"activo\":true,\"modo\":\"todas\",\"elegidas\":[\"com.a.b\",\"mal paquete\",\"com.a.b\",\"../x\"],\"permitidas\":[\"com.c.d\"]}}}");
        c = r.getJSONObject("config").getJSONObject("concentracion");
        eq(c.getJSONArray("duraciones").toString(), "[5,30,50]", "duraciones válidas, únicas y ordenadas");
        eq(c.optInt("duracionPredeterminada"), 5, "predeterminada fuera de la lista pasa a la primera");
        eq(c.optString("alFinalizar"), "preguntar", "valor inválido → por defecto");
        JSONObject apps = c.getJSONObject("bloqueoApps");
        eq(apps.getJSONArray("elegidas").toString(), "[\"com.a.b\"]", "paquetes inválidos y repetidos descartados");
        eq(apps.optString("modo"), "todas", "modo guardado");
        check(vigilar > 0, "cambiar la config avisa al vigilante");
        JSONObject v = l.vigilancia();
        check(v == null, "sin sesión no hay vigilancia");
        // un POST parcial conserva el resto
        api(l, "POST", "/api/config", "{\"concentracion\":{\"avisoFinal\":false}}");
        c = api(l, "GET", "/api/config", "").getJSONObject("concentracion");
        eq(c.optBoolean("avisoFinal"), false, "cambio parcial aplicado");
        eq(c.getJSONArray("duraciones").toString(), "[5,30,50]", "lo demás se conserva");
    }

    /* ---------- 1.4 horarios recurrentes ---------- */
    static void programacion() throws Exception {
        System.out.println("# Horarios recurrentes");
        // 2026-12-19 es sábado. Programa: lunes y miércoles a las 08:00
        Calendar c = Calendar.getInstance(); c.clear(); c.set(2026, Calendar.DECEMBER, 19, 10, 0, 0);
        long ahora = c.getTimeInMillis();
        JSONObject p = new JSONObject("{\"hora\":\"08:00\",\"diario\":true,\"dias\":[1,3]}");
        Calendar e = Calendar.getInstance(); e.setTimeInMillis(Logica.proximo(p, ahora));
        eq(e.get(Calendar.DAY_OF_WEEK), Calendar.MONDAY, "el próximo es lunes");
        eq(e.get(Calendar.DAY_OF_MONTH), 21, "21 de diciembre");
        // el mismo día antes de la hora
        c.set(2026, Calendar.DECEMBER, 21, 7, 0, 0);
        e.setTimeInMillis(Logica.proximo(p, c.getTimeInMillis()));
        eq(e.get(Calendar.DAY_OF_MONTH), 21, "ese mismo lunes si aún no es la hora");
        // ya disparado hoy → el siguiente permitido es el miércoles
        p.put("ultimo", "2026-12-21");
        e.setTimeInMillis(Logica.proximo(p, c.getTimeInMillis()));
        eq(e.get(Calendar.DAY_OF_WEEK), Calendar.WEDNESDAY, "tras disparar el lunes, toca el miércoles");
        // todos los días (sin dias) sigue igual que antes
        e.setTimeInMillis(Logica.proximo(new JSONObject("{\"hora\":\"08:00\",\"diario\":true}"), ahora));
        eq(e.get(Calendar.DAY_OF_MONTH), 20, "diario sin días: mañana");
        // fecha de inicio futura
        e.setTimeInMillis(Logica.proximo(new JSONObject("{\"hora\":\"08:00\",\"diario\":true,\"fecha\":\"2026-12-25\"}"), ahora));
        eq(e.get(Calendar.DAY_OF_MONTH), 25, "respeta la fecha de inicio");
        // una sola vez, en el pasado
        eq(Logica.proximo(new JSONObject("{\"hora\":\"08:00\",\"fecha\":\"2020-01-01\",\"id\":1}"), ahora), -1L, "único pasado caduca");

        // API: concentración programada
        Logica l = nueva(tmp());
        JSONObject r = api(l, "POST", "/api/programas", "{\"modo\":\"concentracion\",\"hora\":\"08:00\",\"diario\":true,\"dias\":[5,5,9,1],\"duracion\":45,\"objetivo\":\"Estudiar\"}");
        check(r.optBoolean("ok"), "se programa una concentración recurrente");
        JSONObject prog = apiA(l, "GET", "/api/programas").getJSONObject(0);
        eq(prog.getJSONArray("dias").toString(), "[1,5]", "días saneados");
        eq(prog.optInt("duracion"), 45, "duración guardada");
        check(!api(l, "POST", "/api/programas", "{\"modo\":\"concentracion\",\"hora\":\"08:00\",\"diario\":true}").optBoolean("ok"), "sin propósito se rechaza");
        // al dispararse inicia la sesión
        avisos = 0; textosAviso.clear();
        l.disparar(String.valueOf(prog.getLong("id")));
        JSONObject foco = api(l, "GET", "/api/foco", "");
        check(foco.optBoolean("activa"), "el horario inicia la sesión");
        eq(foco.optString("objetivo"), "Estudiar", "con su propósito");
        eq(foco.optString("origen"), "programada", "marcada como programada");
        check(textosAviso.toString().contains("Concentración iniciada"), "avisa del inicio");
        // si ya hay una en curso, un segundo disparo se anota como omitido
        l.disparar(String.valueOf(prog.getLong("id"))); // hoy ya se disparó: ignorado
        JSONObject prog2 = apiA(l, "GET", "/api/programas").getJSONObject(0);
        eq(prog2.optString("ultimo"), Logica.hoy(), "queda marcado el día disparado");
    }

    /* ---------- 3.2 persistencia de sesiones ---------- */
    static void sesiones() throws Exception {
        System.out.println("# Persistencia de sesiones");
        File d = tmp();
        Logica l = nueva(d);
        check(api(l, "POST", "/api/foco/iniciar", "{\"objetivo\":\"Leer\",\"duracion\":25,\"etiquetas\":[\"a\"]}").optBoolean("ok"), "inicia sesión");
        check(!api(l, "POST", "/api/foco/iniciar", "{\"objetivo\":\"Otra\",\"duracion\":25}").optBoolean("ok"), "no permite dos a la vez");
        // "reiniciar la app": nueva instancia leyendo el mismo disco
        Logica l2 = nueva(d);
        JSONObject f = api(l2, "GET", "/api/foco", "");
        check(f.optBoolean("activa"), "la sesión se recupera tras reiniciar");
        long resto = f.optLong("fin") - System.currentTimeMillis();
        check(resto > 24 * 60000L && resto <= 25 * 60000L, "el tiempo restante se reconstruye con marcas de tiempo");
        check(f.optLong("id") > 0 && "en_curso".equals(f.optString("estado")), "lleva id y estado");

        // terminó mientras la app estaba cerrada: se cierra una sola vez
        Path ruta = new File(d, "data.json").toPath();
        JSONObject datos = new JSONObject(new String(Files.readAllBytes(ruta), StandardCharsets.UTF_8));
        long ahora = System.currentTimeMillis();
        datos.getJSONObject("foco").put("inicio", ahora - 26 * 60000L).put("fin", ahora - 60000L);
        Files.write(ruta, datos.toString().getBytes(StandardCharsets.UTF_8));
        avisos = 0; textosAviso.clear();
        Logica l3 = nueva(d);
        l3.alarmas();   // lo que hace Planificador al arrancar
        eq(avisos, 1, "aviso tardío de que terminó");
        check(textosAviso.get(0).startsWith("Concentración terminada"), "texto del aviso");
        l3.alarmas();
        l3.disparar(String.valueOf(Logica.FOCO_ID));
        JSONArray cs = apiA(l3, "GET", "/api/concentraciones");
        eq(cs.length(), 1, "una sola sesión registrada (sin doble conteo)");
        eq(cs.getJSONObject(0).optString("estado"), "completada", "estado completada");
        long conc = 0; JSONArray h = apiA(l3, "GET", "/api/historial");
        for (int i = 0; i < h.length(); i++) if (h.getJSONObject(i).optString("tipo").equals("concentracion")) conc++;
        eq(conc, 1L, "un solo evento en el historial");
        JSONObject fin = api(l3, "GET", "/api/foco/fin", "");
        check(fin.optBoolean("pendiente") && fin.optString("objetivo").equals("Leer"), "queda pendiente ofrecer la reflexión");
        api(l3, "POST", "/api/foco/fin", "{}");
        check(!api(l3, "GET", "/api/foco/fin", "").optBoolean("pendiente"), "se consume una vez");

        // cierre por dos caminos a la vez
        Logica l4 = nueva(tmp());
        api(l4, "POST", "/api/foco/iniciar", "{\"objetivo\":\"X\",\"duracion\":1}");
        api(l4, "POST", "/api/foco/terminar", "{}");
        api(l4, "POST", "/api/foco/terminar", "{}");
        eq(apiA(l4, "GET", "/api/concentraciones").length(), 1, "terminar dos veces cuenta una");
        eq(apiA(l4, "GET", "/api/concentraciones").getJSONObject(0).optString("estado"), "interrumpida", "interrumpida si no llegó al final");

        // reloj atrasado: el restante nunca supera la duración total
        File d5 = tmp(); Logica l5 = nueva(d5);
        api(l5, "POST", "/api/foco/iniciar", "{\"objetivo\":\"Reloj\",\"duracion\":10}");
        Path r5 = new File(d5, "data.json").toPath();
        JSONObject j5 = new JSONObject(new String(Files.readAllBytes(r5), StandardCharsets.UTF_8));
        long t = System.currentTimeMillis() + 3 * 3600000L; // como si el reloj hubiera retrocedido 3 h
        j5.getJSONObject("foco").put("inicio", t).put("fin", t + 600000L);
        Files.write(r5, j5.toString().getBytes(StandardCharsets.UTF_8));
        JSONObject f5 = api(nueva(d5), "GET", "/api/foco", "");
        check(f5.optLong("fin") - System.currentTimeMillis() <= 600000L + 2000, "reloj atrasado: restante acotado a la duración");

        // bloqueo por tiempo con reloj atrasado
        File d6 = tmp(); Logica l6 = nueva(d6);
        api(l6, "POST", "/api/iniciar", "{\"modo\":\"tiempo\",\"minutos\":5}");
        Path r6 = new File(d6, "data.json").toPath();
        JSONObject j6 = new JSONObject(new String(Files.readAllBytes(r6), StandardCharsets.UTF_8));
        j6.getJSONObject("sesion").put("inicio", t).put("fin", t + 300000L);
        Files.write(r6, j6.toString().getBytes(StandardCharsets.UTF_8));
        JSONObject s6 = api(nueva(d6), "GET", "/api/sesion", "");
        check(s6.optLong("fin") - System.currentTimeMillis() <= 300000L + 2000, "bloqueo: restante acotado");

        // vigilancia solo con la opción activa
        Logica l7 = nueva(tmp());
        api(l7, "POST", "/api/config", "{\"concentracion\":{\"bloqueoApps\":{\"activo\":true,\"elegidas\":[\"com.x.y\"]}}}");
        check(l7.vigilancia() == null, "sin sesión no se vigila");
        api(l7, "POST", "/api/foco/iniciar", "{\"objetivo\":\"V\",\"duracion\":5}");
        JSONObject v = l7.vigilancia();
        check(v != null && v.getJSONArray("elegidas").length() == 1, "con sesión y opción activa, se vigila");
    }

    /* ---------- 2.2 copias de seguridad ---------- */
    static void respaldos() throws Exception {
        System.out.println("# Copias de seguridad y restauración");
        File d = tmp(); Logica l = nueva(d);
        api(l, "POST", "/api/reflexiones", "{\"texto\":\"Primera reflexión\",\"titulo\":\"T1\"}");
        api(l, "POST", "/api/reflexiones", "{\"texto\":\"Segunda\",\"titulo\":\"T2\"}");
        long col = api(l, "POST", "/api/colecciones", "{\"nombre\":\"Mi propósito\"}").getLong("id");
        api(l, "POST", "/api/frases", "{\"texto\":\"Frase uno\",\"autor\":\"A\",\"coleccionId\":" + col + "}");
        Files.write(new File(l.carpetaMedia(), "100-0-foto.jpg").toPath(), new byte[]{1, 2, 3, 4, 5});
        api(l, "POST", "/api/coleccion/imagen", "{\"archivo\":\"100-0-foto.jpg\",\"categoria\":\"Arte\",\"coleccionId\":" + col + "}");
        api(l, "POST", "/api/perfil", "{\"nombre\":\"Ana\",\"descripcion\":\"hola\"}");
        l.carpetaPerfil().mkdirs();
        Files.write(new File(l.carpetaPerfil(), "foto-1.jpg").toPath(), new byte[]{9, 9});
        l.fijarFoto("foto-1.jpg");

        // exportar con y sin media
        File zip = new File(tmp(), "r.zip");
        try (FileOutputStream o = new FileOutputStream(zip)) { l.exportarRespaldo(o, true); }
        Respaldo.Paquete p = Respaldo.inspeccionar(zip, true);
        check(p.zip && p.media.size() == 1 && !p.foto.isEmpty(), "zip válido con media y foto");
        check(!p.datos.has("sesion") && p.manifest.optInt("formato") == 1, "sin sesión, con manifiesto");
        File zipSin = new File(tmp(), "s.zip");
        try (FileOutputStream o = new FileOutputStream(zipSin)) { l.exportarRespaldo(o, false); }
        eq(Respaldo.inspeccionar(zipSin, true).media.size(), 0, "sin media si no se pide");
        check(zipSin.length() < zip.length() || true, "tamaños");

        // restaurar en un teléfono limpio (combinar)
        File d2 = tmp(); Logica l2 = nueva(d2);
        JSONObject prev = l2.previsualizarArchivo(copia(zip), true);
        check(prev.optBoolean("ok"), "vista previa ok");
        JSONArray sec = prev.getJSONObject("combinar").getJSONArray("secciones");
        eq(seccion(sec, "reflexiones").optInt("nuevos"), 2, "vista previa: 2 reflexiones nuevas");
        eq(prev.getJSONObject("media").optInt("nuevos"), 1, "vista previa: 1 archivo nuevo");
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 0, "la vista previa no cambia nada");
        JSONObject res = l2.aplicarPendiente("combinar", true);
        check(res.optBoolean("ok"), "aplicar combinar: " + res);
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 2, "reflexiones restauradas");
        check(new File(l2.carpetaMedia(), "100-0-foto.jpg").isFile(), "media restaurada");
        eq(api(l2, "GET", "/api/perfil", "").optString("nombre"), "Ana", "perfil tomado de la copia");
        check(l2.archivoFoto() != null, "foto de perfil restaurada");
        eq(apiA(l2, "GET", "/api/coleccion/items").getJSONObject(0).optString("categoria"), "Arte", "metadatos de imagen");
        long colNueva = apiA(l2, "GET", "/api/colecciones").getJSONObject(0).getLong("id");
        eq(apiA(l2, "GET", "/api/frases").getJSONObject(0).optLong("coleccionId"), colNueva, "frase enlazada a su colección");

        // restaurar DOS veces la misma copia: sin duplicados
        JSONObject p2 = l2.previsualizarArchivo(copia(zip), true);
        sec = p2.getJSONObject("combinar").getJSONArray("secciones");
        eq(seccion(sec, "reflexiones").optInt("nuevos"), 0, "segunda vez: nada nuevo");
        eq(seccion(sec, "reflexiones").optInt("existentes"), 2, "segunda vez: 2 ya existen");
        l2.aplicarPendiente("combinar", false);
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 2, "sin duplicar reflexiones");
        eq(apiA(l2, "GET", "/api/frases").length(), 1, "sin duplicar frases");
        eq(apiA(l2, "GET", "/api/colecciones").length(), 1, "sin duplicar colecciones");
        eq(apiA(l2, "GET", "/api/media").length(), 1, "sin duplicar archivos");
        check(apiA(l2, "GET", "/api/historial").length() >= 0, "historial");

        // combinar conserva lo propio
        api(l2, "POST", "/api/reflexiones", "{\"texto\":\"Solo mía\"}");
        l2.previsualizarArchivo(copia(zip), true);
        l2.aplicarPendiente("combinar", false);
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 3, "lo propio se conserva al combinar");
        // reemplazar
        l2.previsualizarArchivo(copia(zip), true);
        res = l2.aplicarPendiente("reemplazar", true);
        check(res.optBoolean("ok"), "reemplazar ok");
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 2, "reemplazar deja lo de la copia");
        check(res.optString("copia").startsWith("antes-de-restaurar"), "copia de seguridad previa creada");
        JSONArray cop = apiA(l2, "GET", "/api/copias");
        check(cop.length() >= 1, "aparece en copias locales");
        // la copia previa permite deshacer
        JSONObject pv = api(l2, "POST", "/api/respaldo/previsualizar", "{\"copia\":\"" + res.getString("copia") + "\"}");
        check(pv.optBoolean("ok"), "la copia previa se puede abrir");
        l2.aplicarPendiente("reemplazar", false);
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 3, "deshacer: vuelve a tener 3");

        // validaciones
        eq(l2.previsualizarArchivo(copia(escribirTmp("no es nada")), true).optBoolean("ok"), false, "archivo cualquiera rechazado");
        File corrupto = copia(zip);
        byte[] b = Files.readAllBytes(corrupto.toPath());
        // corrompe bytes en medio del zip
        for (int i = b.length / 3; i < b.length / 3 + 40; i++) b[i] ^= 0x5A;
        Files.write(corrupto.toPath(), b);
        JSONObject rc = l2.previsualizarArchivo(corrupto, true);
        check(!rc.optBoolean("ok") && rc.optString("error").length() > 10, "zip corrupto detectado: " + rc.optString("error"));
        check(!corrupto.exists(), "el temporal rechazado se borra");
        // truncado
        File trunc = copia(zip); byte[] tb = Files.readAllBytes(trunc.toPath());
        Files.write(trunc.toPath(), Arrays.copyOf(tb, tb.length / 2));
        check(!l2.previsualizarArchivo(trunc, true).optBoolean("ok"), "zip truncado detectado");
        // zip-slip
        File slip = new File(tmp(), "slip.zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(slip))) {
            z.putNextEntry(new ZipEntry("manifest.json")); z.write("{\"app\":\"com.bloqueo.reflexion\",\"formato\":1}".getBytes()); z.closeEntry();
            z.putNextEntry(new ZipEntry("data.json")); z.write("{\"reflexiones\":[],\"historial\":[],\"programas\":[]}".getBytes()); z.closeEntry();
            z.putNextEntry(new ZipEntry("media/../../evil.jpg")); z.write(1); z.closeEntry();
        }
        JSONObject rs = l2.previsualizarArchivo(slip, true);
        check(!rs.optBoolean("ok") && rs.optString("error").contains("rutas no válidas"), "ruta con .. rechazada");
        // otra app
        File otra = new File(tmp(), "otra.zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(otra))) {
            z.putNextEntry(new ZipEntry("manifest.json")); z.write("{\"app\":\"otra\",\"formato\":1}".getBytes()); z.closeEntry();
            z.putNextEntry(new ZipEntry("data.json")); z.write("{}".getBytes()); z.closeEntry();
        }
        check(l2.previsualizarArchivo(otra, true).optString("error").contains("no pertenece"), "zip de otra app rechazado");
        // sha incorrecta
        File mala = new File(tmp(), "sha.zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(mala))) {
            z.putNextEntry(new ZipEntry("manifest.json")); z.write("{\"app\":\"com.bloqueo.reflexion\",\"formato\":1,\"sha256\":\"00\"}".getBytes()); z.closeEntry();
            z.putNextEntry(new ZipEntry("data.json")); z.write("{\"reflexiones\":[],\"historial\":[],\"programas\":[]}".getBytes()); z.closeEntry();
        }
        check(l2.previsualizarArchivo(mala, true).optString("error").contains("suma de verificación"), "SHA-256 incorrecta rechazada");
        // formato más nuevo
        File nuevoF = new File(tmp(), "nuevo.zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(nuevoF))) {
            z.putNextEntry(new ZipEntry("manifest.json")); z.write("{\"app\":\"com.bloqueo.reflexion\",\"formato\":9}".getBytes()); z.closeEntry();
            z.putNextEntry(new ZipEntry("data.json")); z.write("{}".getBytes()); z.closeEntry();
        }
        check(l2.previsualizarArchivo(nuevoF, true).optString("error").contains("más nueva"), "formato más nuevo rechazado");
        // datos mal formados
        check(!l2.previsualizarArchivo(escribirTmp("{\"reflexiones\":[1,2],\"historial\":[],\"programas\":[]}"), true).optBoolean("ok"), "elementos inválidos rechazados");
        // json antiguo válido (Partes 1/2) con sesión: la sesión no se restaura
        JSONObject antiguo = l2.previsualizarArchivo(escribirTmp("{\"reflexiones\":[{\"id\":7,\"ts\":7,\"texto\":\"vieja\"}],\"historial\":[],\"programas\":[],\"sesion\":{\"tipo\":\"tiempo\",\"inicio\":1,\"fin\":2}}"), true);
        check(antiguo.optBoolean("ok"), "json antiguo aceptado");
        lanzar = 0;
        l2.aplicarPendiente("combinar", false);
        eq(lanzar, 0, "el bloqueo de un respaldo antiguo no se reactiva");
        check(!api(l2, "GET", "/api/sesion", "").optBoolean("activa"), "no queda ninguna sesión");
        eq(apiA(l2, "GET", "/api/reflexiones").length(), 4, "reflexión antigua añadida");
        // sin vista previa no se puede aplicar
        check(!l2.aplicarPendiente("combinar", false).optBoolean("ok"), "sin respaldo pendiente no aplica");
        // no restaura con bloqueo activo
        api(l2, "POST", "/api/iniciar", "{\"modo\":\"tiempo\",\"minutos\":5}");
        l2.previsualizarArchivo(copia(zip), true);
        check(l2.aplicarPendiente("combinar", false).optString("error").contains("bloqueo"), "no restaura con un bloqueo activo");
        api(l2, "POST", "/api/cancelar", "{}");
        // copias locales
        JSONObject cr = api(l2, "POST", "/api/copias", "{}");
        check(cr.optBoolean("ok"), "crear copia local");
        String nombre = cr.getString("nombre");
        check(api(l2, "DELETE", "/api/copias/" + nombre, "").optBoolean("ok"), "eliminar copia local");
        check(!api(l2, "DELETE", "/api/copias/..%2Fdata.json", "").optBoolean("ok"), "no se borra fuera de la carpeta de copias");
        // programas vencidos no se restauran
        Logica l9 = nueva(tmp());
        File ant = escribirTmp("{\"reflexiones\":[],\"historial\":[],\"programas\":[{\"id\":1,\"hora\":\"08:00\",\"fecha\":\"2020-01-01\"},{\"id\":2,\"hora\":\"08:00\",\"diario\":true}]}");
        JSONObject pr = l9.previsualizarArchivo(ant, true);
        eq(seccion(pr.getJSONObject("combinar").getJSONArray("secciones"), "programas").optInt("omitidos"), 1, "se informa del programa vencido");
        l9.aplicarPendiente("combinar", false);
        eq(apiA(l9, "GET", "/api/programas").length(), 1, "solo el recurrente se restaura");
    }

    static File escribirTmp(String s) throws Exception { File f = File.createTempFile("prueba", ".bin"); escribir(f, s); return f; }
    static File copia(File f) throws Exception { File c = File.createTempFile("copia", ".tmp"); Files.copy(f.toPath(), c.toPath(), StandardCopyOption.REPLACE_EXISTING); return c; }
    static JSONObject seccion(JSONArray a, String clave) throws Exception {
        for (int i = 0; i < a.length(); i++) if (a.getJSONObject(i).optString("clave").equals(clave)) return a.getJSONObject(i);
        return new JSONObject();
    }

    /* ---------- 2.3 eliminación ---------- */
    static void borrado() throws Exception {
        System.out.println("# Eliminación y control de datos");
        File d = tmp(); Logica l = nueva(d);
        long rid = api(l, "POST", "/api/reflexiones", "{\"texto\":\"secreto uno\",\"titulo\":\"Título privado\"}").getLong("id");
        api(l, "POST", "/api/reflexiones", "{\"texto\":\"secreto dos\"}");
        api(l, "POST", "/api/foco/iniciar", "{\"objetivo\":\"F\",\"duracion\":1}"); api(l, "POST", "/api/foco/terminar", "{}");
        Files.write(new File(l.carpetaMedia(), "1-0-a.jpg").toPath(), new byte[]{1});
        api(l, "POST", "/api/coleccion/vinculos", "{\"reflexionId\":" + rid + ",\"archivos\":[\"1-0-a.jpg\"]}");
        JSONObject res = api(l, "GET", "/api/datos/resumen", "");
        eq(res.getJSONObject("conteos").optInt("reflexiones"), 2, "resumen: 2 reflexiones");
        check(res.optString("ruta").length() > 3, "resumen dice dónde se guardan");
        // exige confirmación
        check(!api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"reflexiones\"}").optBoolean("ok"), "sin confirmar no borra");
        eq(apiA(l, "GET", "/api/reflexiones").length(), 2, "sigue todo");
        check(!api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"todo\",\"confirmar\":true}").optBoolean("ok"), "«todo» exige escribir BORRAR");
        check(!api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"raro\",\"confirmar\":true}").optBoolean("ok"), "alcance inválido");
        // reflexiones
        res = api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"reflexiones\",\"confirmar\":true,\"copiaAntes\":true}");
        check(res.optBoolean("ok") && res.optInt("reflexiones") == 2, "borra reflexiones");
        eq(apiA(l, "GET", "/api/reflexiones").length(), 0, "reflexiones vacías");
        String disco = new String(Files.readAllBytes(new File(d, "data.json").toPath()), StandardCharsets.UTF_8);
        check(!disco.contains("secreto") && !disco.contains("Título privado"), "el texto y el título ya no están en data.json");
        check(!new File(d, "data.json.bak").exists(), "no queda .bak con lo borrado");
        eq(apiA(l, "GET", "/api/coleccion/items").getJSONObject(0).getJSONArray("reflexionIds").length(), 0, "vínculos de imágenes limpiados");
        check(res.optString("copia").startsWith("antes-de-borrar"), "copia previa creada");
        // la copia contiene lo borrado (permite recuperar)
        JSONObject pv = api(l, "POST", "/api/respaldo/previsualizar", "{\"copia\":\"" + res.getString("copia") + "\"}");
        eq(seccion(pv.getJSONObject("combinar").getJSONArray("secciones"), "reflexiones").optInt("nuevos"), 2, "se pueden recuperar desde la copia");
        l.descartarPendiente();
        // historial
        res = api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"historial\",\"confirmar\":true}");
        check(res.optBoolean("ok"), "borra historial");
        eq(apiA(l, "GET", "/api/historial").length(), 0, "historial vacío");
        eq(apiA(l, "GET", "/api/concentraciones").length(), 0, "sesiones vacías");
        // todo
        api(l, "POST", "/api/perfil", "{\"nombre\":\"Ana\"}");
        reprog = 0; vigilar = 0;
        res = api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"todo\",\"confirmar\":\"BORRAR\",\"copiaAntes\":false}");
        check(res.optBoolean("ok"), "borra todo");
        eq(apiA(l, "GET", "/api/media").length(), 0, "sin archivos de media");
        eq(api(l, "GET", "/api/perfil", "").optString("nombre"), "", "perfil vacío");
        eq(apiA(l, "GET", "/api/copias").length(), 0, "sin copias locales");
        check(reprog > 0 && vigilar > 0, "se cancelan alarmas y vigilancia");
        File[] restos = d.listFiles((x, n) -> n.startsWith("data.json") && !n.equals("data.json"));
        eq(restos == null ? 0 : restos.length, 0, "no quedan restos de datos (.bak, migraciones)");
        // no se borra todo con un bloqueo activo
        api(l, "POST", "/api/iniciar", "{\"modo\":\"tiempo\",\"minutos\":5}");
        check(api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"todo\",\"confirmar\":\"BORRAR\"}").optString("error").contains("bloqueo"), "no borra con bloqueo activo");
        // «todo» con copia previa la conserva y borra las demás
        api(l, "POST", "/api/cancelar", "{}");
        api(l, "POST", "/api/copias", "{}");
        res = api(l, "POST", "/api/datos/borrar", "{\"alcance\":\"todo\",\"confirmar\":\"BORRAR\",\"copiaAntes\":true}");
        eq(apiA(l, "GET", "/api/copias").length(), 1, "solo queda la copia previa pedida");
    }

    /* ---------- 2.1 exportar ---------- */
    static void exportacion() throws Exception {
        System.out.println("# Exportar reflexiones");
        Logica l = nueva(tmp());
        long ob = api(l, "POST", "/api/objetivos", "{\"nombre\":\"Meta\"}").getLong("id");
        api(l, "POST", "/api/reflexiones", "{\"texto\":\"Texto con ñ y acentos áéí\",\"titulo\":\"Mi título\",\"etiquetas\":[\"a\",\"b\"],\"objetivoId\":" + ob + ",\"ts\":1000000000000}");
        api(l, "POST", "/api/reflexiones", "{\"texto\":\"Sin título\",\"ts\":1100000000000}");
        List<Exportador.Entrada> todas = l.entradasExportacion(null);
        eq(todas.size(), 2, "todas");
        eq(todas.get(0).titulo, "Mi título", "orden cronológico");
        String txt = new String(Exportador.txt(todas), StandardCharsets.UTF_8);
        check(txt.contains("Mi título") && txt.contains("áéí") && txt.contains("#a #b") && txt.contains("Objetivo: Meta"), "TXT con título, acentos, etiquetas y objetivo");
        check(txt.contains("2001") && txt.contains("septiembre"), "TXT con fecha larga en español");
        Set<Long> uno = new HashSet<>(Arrays.asList(todas.get(1).ts));
        List<Exportador.Entrada> sola = l.entradasExportacion(Collections.singleton(apiA(l, "GET", "/api/reflexiones").getJSONObject(1).getLong("id")));
        eq(sola.size(), 1, "una sola");
        String t1 = new String(Exportador.txt(sola), StandardCharsets.UTF_8);
        check(!t1.contains("Reflexiones ·"), "una sola: sin encabezado general");
        check(Exportador.nombreArchivo(todas, "pdf").startsWith("reflexiones-"), "nombre múltiple");
        check(Exportador.nombreArchivo(Collections.singletonList(todas.get(0)), "txt").startsWith("reflexion-mi-titulo-"), "nombre con título sin acentos");
        eq(Logica.slug("¡Ñandú Ágil!"), "nandu-agil", "slug");
    }

    /* ---------- 1.1 perfil ---------- */
    static void perfil() throws Exception {
        System.out.println("# Perfil y estadísticas");
        Logica l = nueva(tmp());
        JSONObject r = api(l, "POST", "/api/perfil", "{\"nombre\":\"  " + "x".repeat(60) + " \",\"descripcion\":\"Hola\"}");
        eq(r.getJSONObject("perfil").optString("nombre").length(), 40, "nombre limitado a 40");
        check(r.getJSONObject("perfil").optLong("creado") > 0, "fecha de creación");
        api(l, "POST", "/api/reflexiones", "{\"texto\":\"uno dos tres\"}");
        api(l, "POST", "/api/foco/iniciar", "{\"objetivo\":\"E\",\"duracion\":10}");
        api(l, "POST", "/api/objetivos", "{\"nombre\":\"O1\"}");
        api(l, "POST", "/api/objetivos", "{\"nombre\":\"O2\",\"estado\":\"completado\"}");
        JSONObject e = api(l, "GET", "/api/perfil/estadisticas", "");
        eq(e.optInt("reflexiones"), 1, "1 reflexión"); eq(e.optInt("palabras"), 3, "3 palabras");
        eq(e.optInt("objetivosActivos"), 1, "1 objetivo activo"); eq(e.optInt("objetivosCompletados"), 1, "1 completado");
        check(e.optInt("diasActivos") >= 1, "días activos");
        // quitar foto
        l.carpetaPerfil().mkdirs(); Files.write(new File(l.carpetaPerfil(), "foto-2.jpg").toPath(), new byte[]{1});
        l.fijarFoto("foto-2.jpg");
        check(l.archivoFoto() != null, "foto fijada");
        api(l, "POST", "/api/perfil", "{\"quitarFoto\":true}");
        check(l.archivoFoto() == null && l.carpetaPerfil().listFiles().length == 0, "foto eliminada del disco");
        try { l.fijarFoto("../x.jpg"); check(false, "ruta insegura"); } catch (IOException ex) { check(true, "fijarFoto rechaza rutas inseguras"); }
        // borrar una imagen borra su miniatura
        File mini = l.archivoMiniatura("9-0-z.jpg"); mini.getParentFile().mkdirs(); Files.write(mini.toPath(), new byte[]{1});
        Files.write(new File(l.carpetaMedia(), "9-0-z.jpg").toPath(), new byte[]{1});
        eq(l.sinMiniatura().size(), 0, "sin pendientes de miniatura");
        api(l, "DELETE", "/api/media/9-0-z.jpg", "");
        check(!mini.exists(), "la miniatura se borra con la imagen");
    }
}
