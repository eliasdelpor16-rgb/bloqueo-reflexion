package com.bloqueo.reflexion;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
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

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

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
        s.setTextZoom(zoomTexto(w.getContext()));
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
    public void elegirArchivos() {
        if (act instanceof MainActivity) ((MainActivity) act).elegirArchivos();
    }

    /* ---------- apariencia ---------- */

    /** Tamaño de texto en %: «auto» sigue el tamaño de letra del sistema. */
    static int zoomTexto(Context c) {
        String v = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE).getString("texto", "auto");
        int pct;
        if ("auto".equals(v)) pct = Math.round(c.getResources().getConfiguration().fontScale * 100);
        else {
            try { pct = Integer.parseInt(v); } catch (NumberFormatException e) { pct = 100; }
        }
        return Math.max(80, Math.min(200, pct));
    }

    @JavascriptInterface
    public String ajuste(String clave) {
        return act.getSharedPreferences("ajustes", Context.MODE_PRIVATE).getString(String.valueOf(clave), "");
    }

    @JavascriptInterface
    public void guardarAjuste(String clave, String valor) {
        if (clave == null || valor == null || !clave.matches("tema|acento|texto|anim") || !valor.matches("[a-z0-9]{1,16}")) return;
        act.getSharedPreferences("ajustes", Context.MODE_PRIVATE).edit().putString(clave, valor).apply();
        if ("texto".equals(clave)) {
            act.runOnUiThread(new Runnable() {
                @Override public void run() { if (web != null) web.getSettings().setTextZoom(zoomTexto(act)); }
            });
        }
    }

    /* ---------- dispositivo, apps y carpetas ---------- */

    @JavascriptInterface
    public String dispositivo() {
        try {
            return new JSONObject().put("sdk", Build.VERSION.SDK_INT).put("android", Build.VERSION.RELEASE)
                    .put("fabricante", Build.MANUFACTURER).put("modelo", Build.MODEL).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /** Apps con icono de lanzador (para elegir cuáles bloquear). */
    @JavascriptInterface
    public String apps() {
        try {
            PackageManager pm = act.getPackageManager();
            List<ResolveInfo> l = pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            final List<String[]> r = new ArrayList<String[]>();
            java.util.Set<String> vistos = new java.util.HashSet<String>();
            for (ResolveInfo ri : l) {
                String p = ri.activityInfo.packageName;
                if (p.equals(act.getPackageName()) || !vistos.add(p)) continue;
                r.add(new String[]{p, String.valueOf(ri.loadLabel(pm))});
            }
            final java.text.Collator col = java.text.Collator.getInstance();
            Collections.sort(r, new Comparator<String[]>() {
                @Override public int compare(String[] a, String[] b) { return col.compare(a[1], b[1]); }
            });
            JSONArray out = new JSONArray();
            for (String[] x : r) out.put(new JSONObject().put("p", x[0]).put("n", x[1]));
            return out.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    @JavascriptInterface
    public String perfilDir() {
        return lg.carpetaPerfil().getAbsolutePath();
    }

    /* ---------- acciones con archivos (el resultado vuelve por desdeAndroid) ---------- */

    @JavascriptInterface
    public void elegirFoto() {
        if (act instanceof MainActivity) ((MainActivity) act).elegirFoto();
    }

    @JavascriptInterface
    public void exportarRespaldo(boolean conMedia) {
        if (act instanceof MainActivity) ((MainActivity) act).exportarRespaldo(conMedia);
    }

    @JavascriptInterface
    public void elegirRespaldo() {
        if (act instanceof MainActivity) ((MainActivity) act).elegirRespaldo();
    }

    /** formato: «pdf» o «txt»; ids: «todas» o identificadores separados por comas. */
    @JavascriptInterface
    public void exportarReflexiones(String formato, String ids) {
        if (act instanceof MainActivity) ((MainActivity) act).exportarReflexiones(formato, ids);
    }

    @JavascriptInterface
    public void generarMiniaturas() {
        if (act instanceof MainActivity) ((MainActivity) act).generarMiniaturas();
    }

    @JavascriptInterface
    public boolean probarNotificacion() {
        return Lanzador.aviso(act, "Prueba de notificación", "Si ves este mensaje, las notificaciones funcionan.", "permisos");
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

    /** ¿Tiene la app «Acceso de uso» (necesario para saber qué app está en primer plano)? */
    static boolean usoConcedido(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int modo = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), c.getPackageName());
            return modo == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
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
            o.put("uso", usoConcedido(act));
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
        } else if ("uso".equals(cual)) {
            i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
        } else if ("app".equals(cual)) {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pk));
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
