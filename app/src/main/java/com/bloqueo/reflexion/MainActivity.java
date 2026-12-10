package com.bloqueo.reflexion;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.webkit.WebView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Pantalla principal: carga index.html (Inicio, Colección, Historial y Reflexiones). */
public class MainActivity extends Activity {
    private static final int PEDIR_ARCHIVOS = 11;
    private WebView web;
    private Logica lg;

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
        Planificador.reprogramar(this);
    }

    private static String ruta(Intent i) {
        String r = i == null ? null : i.getStringExtra("ruta");
        return (r == null || r.isEmpty()) ? "" : "#/" + r;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String r = intent.getStringExtra("ruta");
        if (r != null && !r.isEmpty()) web.evaluateJavascript("location.hash='#/" + r + "'", null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // si hay un bloqueo en curso, se vuelve a él
        if (lg.bloqueoActivo()) startActivity(new Intent(this, LockActivity.class));
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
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

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int pedido, int resultado, Intent datos) {
        super.onActivityResult(pedido, resultado, datos);
        if (pedido != PEDIR_ARCHIVOS || resultado != RESULT_OK || datos == null) return;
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
        } catch (Exception e) {
            // se omite el archivo que no se pudo copiar
        }
    }
}
