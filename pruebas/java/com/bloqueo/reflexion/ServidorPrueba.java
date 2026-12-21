package com.bloqueo.reflexion;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONObject;

import java.io.*;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/**
 * Servidor de pruebas: sirve las pantallas (assets) y expone la Logica REAL como si fuera el puente de Android,
 * para probar la interfaz con un navegador. No forma parte de la app.
 * Uso: ServidorPrueba <puerto> <carpeta assets> <carpeta de datos>
 */
public class ServidorPrueba {
    static volatile Logica lg;
    static File datos;
    static final List<String> avisos = Collections.synchronizedList(new ArrayList<String>());
    static int vigilar;

    static Logica nueva() {
        return new Logica(datos, new Logica.Salida() {
            public void lanzarBloqueo() { avisos.add("lanzarBloqueo"); }
            public boolean notificar(String m) { avisos.add("notificar:" + m); return true; }
            public boolean aviso(String t, String m, String r) { avisos.add("aviso:" + t + "|" + m); return true; }
            public void reprogramar() { }
            public void vigilar() { vigilar++; }
        });
    }

    static String consulta(HttpExchange ex, String k) throws Exception {
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return "";
        for (String p : q.split("&")) {
            String[] kv = p.split("=", 2);
            if (kv[0].equals(k)) return URLDecoder.decode(kv.length > 1 ? kv[1] : "", "UTF-8");
        }
        return "";
    }

    static void responder(HttpExchange ex, int codigo, String tipo, byte[] cuerpo) throws IOException {
        ex.getResponseHeaders().set("Content-Type", tipo);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(codigo, cuerpo.length);
        try (OutputStream o = ex.getResponseBody()) { o.write(cuerpo); }
    }

    static String tipo(String n) {
        n = n.toLowerCase();
        if (n.endsWith(".html")) return "text/html; charset=utf-8";
        if (n.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (n.endsWith(".css")) return "text/css";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".mp4")) return "video/mp4";
        return "application/octet-stream";
    }

    public static void main(String[] a) throws Exception {
        int puerto = Integer.parseInt(a[0]);
        final File assets = new File(a[1]);
        datos = new File(a[2]);
        datos.mkdirs();
        lg = nueva();
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", puerto), 0);
        s.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4));
        s.createContext("/", new com.sun.net.httpserver.HttpHandler() {
            public void handle(HttpExchange ex) throws IOException {
                try {
                    String ruta = ex.getRequestURI().getPath();
                    if (ruta.equals("/__api")) {
                        JSONObject j = new JSONObject(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                        responder(ex, 200, "application/json; charset=utf-8", lg.api(j.getString("m"), j.getString("u"), j.optString("c", "")).getBytes(StandardCharsets.UTF_8));
                    } else if (ruta.equals("/__reiniciar")) {   // como cerrar y volver a abrir la app
                        lg = nueva();
                        lg.alarmas();
                        responder(ex, 200, "text/plain", "ok".getBytes());
                    } else if (ruta.equals("/__retroceder")) {  // simula que pasó el tiempo con la app cerrada
                        File f = new File(datos, "data.json");
                        JSONObject d = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                        JSONObject foco = d.optJSONObject("foco");
                        long h = 2 * 3600000L;
                        if (foco != null) { foco.put("inicio", foco.getLong("inicio") - h); foco.put("fin", foco.getLong("fin") - h); }
                        Files.write(f.toPath(), d.toString().getBytes(StandardCharsets.UTF_8));
                        responder(ex, 200, "text/plain", "ok".getBytes());
                    } else if (ruta.equals("/__prev")) {        // como elegir un archivo de copia
                        responder(ex, 200, "application/json; charset=utf-8", lg.previsualizarArchivo(new File(consulta(ex, "ruta")), false).toString().getBytes(StandardCharsets.UTF_8));
                    } else if (ruta.equals("/__export")) {
                        try (FileOutputStream o = new FileOutputStream(consulta(ex, "ruta"))) { lg.exportarRespaldo(o, "1".equals(consulta(ex, "media"))); }
                        responder(ex, 200, "text/plain", "ok".getBytes());
                    } else if (ruta.equals("/__foto")) {
                        File src = new File(consulta(ex, "src"));
                        lg.carpetaPerfil().mkdirs();
                        Files.copy(src.toPath(), new File(lg.carpetaPerfil(), "foto-1.png").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        lg.fijarFoto("foto-1.png");
                        responder(ex, 200, "text/plain", "ok".getBytes());
                    } else if (ruta.equals("/__avisos")) {
                        responder(ex, 200, "application/json", new org.json.JSONArray(new ArrayList<String>(avisos)).toString().getBytes(StandardCharsets.UTF_8));
                    } else if (ruta.equals("/__vigilar")) {
                        responder(ex, 200, "text/plain", String.valueOf(vigilar).getBytes());
                    } else if (ruta.startsWith("/__media/") || ruta.startsWith("/__perfil/")) {
                        boolean media = ruta.startsWith("/__media/");
                        String rel = URLDecoder.decode(ruta.substring(media ? 9 : 10), "UTF-8");
                        File base = media ? lg.carpetaMedia() : lg.carpetaPerfil();
                        File f = new File(base, rel);
                        if (f.isFile()) responder(ex, 200, tipo(rel), Files.readAllBytes(f.toPath()));
                        else responder(ex, 404, "text/plain", "no".getBytes());
                    } else {
                        File f = new File(assets, ruta.equals("/") ? "index.html" : ruta.substring(1));
                        if (f.isFile()) responder(ex, 200, tipo(f.getName()), Files.readAllBytes(f.toPath()));
                        else responder(ex, 404, "text/plain", "no".getBytes());
                    }
                } catch (Exception e) {
                    byte[] m = String.valueOf(e).getBytes(StandardCharsets.UTF_8);
                    responder(ex, 500, "text/plain", m);
                }
            }
        });
        s.start();
        System.out.println("LISTO " + puerto);
    }
}
