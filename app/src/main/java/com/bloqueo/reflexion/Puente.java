package com.bloqueo.reflexion;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/** Lo que las páginas (HTML) pueden pedirle a la app. En las páginas se usa como "Android". */
public class Puente {
    private final Activity act;
    private final Logica lg;
    private WebView web;

    Puente(Activity a) {
        act = a;
        lg = Nucleo.logica(a);
    }

    static void configurar(WebView w, Puente puente) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        w.setBackgroundColor(0xFF0D0C12);
        puente.web = w;
        w.addJavascriptInterface(puente, "Android");
        w.setWebChromeClient(new WebChromeClient());
        w.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return url == null || !url.startsWith("file:///android_asset/");
            }
        });
    }

    @JavascriptInterface
    public String api(String metodo, String url, String cuerpo) {
        return lg.api(metodo, url, cuerpo);
    }

    @JavascriptInterface
    public String mediaDir() {
        return lg.carpetaMedia().getAbsolutePath();
    }

    @JavascriptInterface
    public void importarDatos() {
        if (act instanceof MainActivity) ((MainActivity) act).importarDatos();
    }

    @JavascriptInterface
    public void exportarDatos() {
        if (act instanceof MainActivity) ((MainActivity) act).exportarDatos();
    }

    @JavascriptInterface
    public void elegirArchivos() {
        if (act instanceof MainActivity) ((MainActivity) act).elegirArchivos();
    }

    @JavascriptInterface
    public void cerrarBloqueo(String destino) {
        if (act instanceof LockActivity) ((LockActivity) act).cerrar(destino);
    }

    /* ---------- tema claro / oscuro ---------- */

    @JavascriptInterface
    public String tema() {
        return act.getSharedPreferences("ajustes", Context.MODE_PRIVATE).getString("tema", "auto");
    }

    @JavascriptInterface
    public void guardarTema(String t) {
        act.getSharedPreferences("ajustes", Context.MODE_PRIVATE).edit().putString("tema", t).apply();
    }

    @JavascriptInterface
    public boolean sistemaOscuro() {
        int modo = act.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return modo == Configuration.UI_MODE_NIGHT_YES;
    }

    /** Pinta las barras del sistema y el fondo de la página con los colores del tema. */
    @JavascriptInterface
    @SuppressWarnings("deprecation")
    public void barras(final boolean oscuro) {
        act.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                int fondo = oscuro ? 0xFF000000 : 0xFFFFFFFF;
                Window w = act.getWindow();
                w.setStatusBarColor(fondo);
                w.setNavigationBarColor(fondo);
                if (web != null) web.setBackgroundColor(fondo);
                if (act instanceof LockActivity) return; // en el bloqueo las barras están ocultas
                View d = w.getDecorView();
                int f = d.getSystemUiVisibility();
                int claras = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                d.setSystemUiVisibility(oscuro ? (f & ~claras) : (f | claras));
            }
        });
    }

    @JavascriptInterface
    public String permisos() {
        JSONObject o = new JSONObject();
        try {
            NotificationManager nm = (NotificationManager) act.getSystemService(Context.NOTIFICATION_SERVICE);
            o.put("overlay", Settings.canDrawOverlays(act));
            o.put("notif", nm.areNotificationsEnabled());
            boolean pantalla = true;
            if (Build.VERSION.SDK_INT >= 34) {
                pantalla = (Boolean) NotificationManager.class.getMethod("canUseFullScreenIntent").invoke(nm);
            }
            o.put("pantalla", pantalla);
            PowerManager pm = (PowerManager) act.getSystemService(Context.POWER_SERVICE);
            o.put("bateria", pm.isIgnoringBatteryOptimizations(act.getPackageName()));
        } catch (Exception e) {
            // se devuelve lo que se alcanzó a leer
        }
        return o.toString();
    }

    @JavascriptInterface
    public void abrirAjuste(String cual) {
        String pk = act.getPackageName();
        Intent i;
        if ("overlay".equals(cual)) {
            i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + pk));
        } else if ("notif".equals(cual)) {
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pk);
        } else if ("pantalla".equals(cual)) {
            i = new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", Uri.parse("package:" + pk));
        } else {
            i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        }
        try {
            act.startActivity(i);
        } catch (Exception e) {
            try {
                act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pk)));
            } catch (Exception x) {
                // sin pantalla de ajustes disponible
            }
        }
    }
}
