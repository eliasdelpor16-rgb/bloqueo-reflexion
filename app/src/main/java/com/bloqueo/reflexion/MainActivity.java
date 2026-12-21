package com.bloqueo.reflexion;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Pantalla principal: carga index.html (Inicio, Colección, Historial, Reflexiones y Ajustes). */
public class MainActivity extends Activity {
    private static final int PEDIR_ARCHIVOS = 11;
    private static final int EXPORTAR_RESPALDO = 14;
    private static final int ELEGIR_RESPALDO = 15;
    private static final int EXPORTAR_REFLEXIONES = 16;
    private static final int ELEGIR_FOTO = 17;
    private static final Set<String> SIN_MINIATURA = Collections.synchronizedSet(new HashSet<String>());

    private WebView web;
    private Logica lg;
    private boolean pendienteMedia;
    private String pendienteFormato = "pdf";
    private Set<Long> pendienteIds;
    private final AtomicBoolean generando = new AtomicBoolean(false);

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        lg = Nucleo.logica(this);
        web = new WebView(this);
        setContentView(web);
        Puente.configurar(web, new Puente(this));
        web.loadUrl("file:///android_asset/index.html" + ruta(getIntent()));
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
        generarMiniaturas();
    }

    private static String ruta(Intent i) {
        String r = i == null ? null : i.getStringExtra("ruta");
        return rutaSegura(r) ? "#/" + r : "";
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String r = intent == null ? null : intent.getStringExtra("ruta");
        if (rutaSegura(r)) web.evaluateJavascript("location.hash=" + JSONObject.quote("#/" + r), null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // si hay un bloqueo en curso, se vuelve a él
        if (lg.bloqueoActivo()) startActivity(new Intent(this, LockActivity.class));
        // se recalculan las alarmas por si cambió la hora, la zona horaria o un permiso mientras la app estaba en segundo plano
        Planificador.reprogramar(this);
        VigilanteService.sincronizar(this);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private static boolean rutaSegura(String r) {
        if (r == null || r.length() > 80) return false;
        String[] partes = r.split("/", -1);
        if (partes.length < 1 || partes.length > 2) return false;
        String seccion = partes[0];
        if (!(seccion.matches("inicio|coleccion|historial|reflexiones|ajustes|concentracion|objetivos|recuerdos|perfil|apariencia|ajustefoco|privacidad|permisos|editor")))
            return false;
        return partes.length == 1 || ("reflexiones".equals(seccion) && partes[1].matches("[0-9]{1,20}"));
    }

    /** Avisa a la página de que terminó algo que empezó con un selector de archivos o un hilo de fondo. */
    private void avisarJs(String evento, JSONObject datos) {
        final String js = "if(window.desdeAndroid)desdeAndroid(" + JSONObject.quote(evento) + "," + JSONObject.quote(datos.toString()) + ")";
        runOnUiThread(new Runnable() {
            @Override public void run() { if (web != null) web.evaluateJavascript(js, null); }
        });
    }

    private static JSONObject resultado(boolean ok, String error) {
        try {
            JSONObject o = new JSONObject().put("ok", ok);
            if (error != null) o.put("error", error);
            return o;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static String sello() {
        return new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date());
    }

    private void documento(final int codigo, final String mime, final String nombre) {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(mime);
                i.putExtra(Intent.EXTRA_TITLE, nombre);
                startActivityForResult(i, codigo);
            }
        });
    }

    /* ---------- respaldos ---------- */

    void exportarRespaldo(boolean conMedia) {
        pendienteMedia = conMedia;
        documento(EXPORTAR_RESPALDO, "application/zip", "respaldo-bloqueo-reflexion-" + sello() + ".zip");
    }

    void elegirRespaldo() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed",
                        "application/json", "application/octet-stream"});
                startActivityForResult(i, ELEGIR_RESPALDO);
            }
        });
    }

    /* ---------- exportar reflexiones ---------- */

    void exportarReflexiones(String formato, String ids) {
        try {
            Set<Long> conjunto = null;
            if (ids != null && !ids.equals("todas")) {
                conjunto = new HashSet<Long>();
                for (String p : ids.split(",")) if (p.trim().matches("[0-9]{1,19}")) conjunto.add(Long.parseLong(p.trim()));
            }
            List<Exportador.Entrada> e = lg.entradasExportacion(conjunto);
            if (e.isEmpty()) {
                avisarJs("reflexionesExportadas", resultado(false, "No hay reflexiones para exportar."));
                return;
            }
            pendienteFormato = "txt".equals(formato) ? "txt" : "pdf";
            pendienteIds = conjunto;
            documento(EXPORTAR_REFLEXIONES, "pdf".equals(pendienteFormato) ? "application/pdf" : "text/plain",
                    Exportador.nombreArchivo(e, pendienteFormato));
        } catch (Exception ex) {
            avisarJs("reflexionesExportadas", resultado(false, "No se pudo preparar la exportación."));
        }
    }

    /* ---------- foto de perfil ---------- */

    void elegirFoto() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("image/*");
                startActivityForResult(i, ELEGIR_FOTO);
            }
        });
    }

    /* ---------- elegir imágenes y videos ---------- */

    void elegirArchivos() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(i, PEDIR_ARCHIVOS);
            }
        });
    }

    /** Crea en segundo plano las miniaturas que falten (la interfaz usa el original mientras tanto). */
    void generarMiniaturas() {
        if (!generando.compareAndSet(false, true)) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                int hechas = 0;
                try {
                    for (String n : lg.sinMiniatura()) {
                        if (SIN_MINIATURA.contains(n)) continue;
                        boolean video = n.matches("(?i).*\\.(mp4|webm|mkv|mov|3gp|m4v)$");
                        if (Imagenes.miniatura(new File(lg.carpetaMedia(), n), lg.archivoMiniatura(n), video)) hechas++;
                        else SIN_MINIATURA.add(n);
                    }
                } finally {
                    generando.set(false);
                }
                if (hechas > 0) {
                    try { avisarJs("miniaturas", new JSONObject().put("n", hechas)); } catch (Exception e) { /* nada */ }
                }
            }
        }).start();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(final int pedido, int resultado, final Intent datos) {
        super.onActivityResult(pedido, resultado, datos);
        if (resultado != RESULT_OK || datos == null) return;
        final Uri uri = datos.getData();
        if (pedido == EXPORTAR_RESPALDO && uri != null) {
            final boolean media = pendienteMedia;
            new Thread(new Runnable() {
                @Override public void run() {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new java.io.IOException("No se pudo abrir el destino.");
                        JSONObject m = lg.exportarRespaldo(out, media);
                        out.flush();
                        avisarJs("respaldoExportado", resultado(true, null).put("media", m.optInt("archivosMedia")));
                    } catch (Exception e) {
                        avisarJs("respaldoExportado", resultado(false, "No se pudo guardar la copia: " + e.getMessage()));
                    }
                }
            }).start();
            return;
        }
        if (pedido == ELEGIR_RESPALDO && uri != null) {
            new Thread(new Runnable() {
                @Override public void run() {
                    File tmp = new File(getCacheDir(), "restaurar-" + System.currentTimeMillis() + ".tmp");
                    try {
                        try (InputStream in = getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(tmp)) {
                            if (in == null) throw new java.io.IOException("No se pudo abrir el archivo.");
                            byte[] buf = new byte[65536];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        }
                        avisarJs("respaldoListo", lg.previsualizarArchivo(tmp, true));
                    } catch (Exception e) {
                        tmp.delete();
                        avisarJs("respaldoListo", resultado(false, "No se pudo leer el archivo: " + e.getMessage()));
                    }
                }
            }).start();
            return;
        }
        if (pedido == EXPORTAR_REFLEXIONES && uri != null) {
            final String formato = pendienteFormato;
            final Set<Long> ids = pendienteIds;
            new Thread(new Runnable() {
                @Override public void run() {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        if (out == null) throw new java.io.IOException("No se pudo abrir el destino.");
                        List<Exportador.Entrada> e = lg.entradasExportacion(ids);
                        if ("pdf".equals(formato)) PdfReflexiones.escribir(out, e);
                        else out.write(Exportador.txt(e));
                        out.flush();
                        avisarJs("reflexionesExportadas", resultado(true, null).put("n", e.size()));
                    } catch (Exception e) {
                        avisarJs("reflexionesExportadas", resultado(false, "No se pudo exportar: " + e.getMessage()));
                    }
                }
            }).start();
            return;
        }
        if (pedido == ELEGIR_FOTO && uri != null) {
            new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        File dir = lg.carpetaPerfil();
                        dir.mkdirs();
                        String nombre = "foto-" + System.currentTimeMillis() + ".jpg";
                        InputStream in = getContentResolver().openInputStream(uri);
                        if (in == null || !Imagenes.fotoPerfil(in, new File(getCacheDir(), "foto.tmp"), new File(dir, nombre)))
                            throw new java.io.IOException("No se pudo leer esa imagen.");
                        lg.fijarFoto(nombre);
                        avisarJs("foto", resultado(true, null));
                    } catch (Exception e) {
                        avisarJs("foto", resultado(false, e.getMessage()));
                    }
                }
            }).start();
            return;
        }
        if (pedido != PEDIR_ARCHIVOS) return;
        final List<Uri> uris = new ArrayList<Uri>();
        if (datos.getClipData() != null) {
            for (int i = 0; i < datos.getClipData().getItemCount(); i++) {
                uris.add(datos.getClipData().getItemAt(i).getUri());
            }
        } else if (datos.getData() != null) {
            uris.add(datos.getData());
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                for (Uri u : uris) copiar(u);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        web.evaluateJavascript("if(window.archivosAgregados)archivosAgregados()", null);
                    }
                });
            }
        }).start();
    }

    private void copiar(Uri u) {
        try {
            String nombre = null;
            Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) nombre = c.getString(0);
                } finally {
                    c.close();
                }
            }
            String mime = getContentResolver().getType(u);
            File destino = new File(lg.carpetaMedia(), lg.nuevoNombre(nombre, mime));
            InputStream in = getContentResolver().openInputStream(u);
            if (in == null) return;
            try {
                OutputStream out = new FileOutputStream(destino);
                try {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                } finally {
                    out.close();
                }
            } finally {
                in.close();
            }
            boolean video = destino.getName().matches("(?i).*\\.(mp4|webm|mkv|mov|3gp|m4v)$");
            Imagenes.miniatura(destino, lg.archivoMiniatura(destino.getName()), video);
        } catch (Exception e) {
            // se omite el archivo que no se pudo copiar
        }
    }
}
