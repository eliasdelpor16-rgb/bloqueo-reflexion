package com.bloqueo.reflexion;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.telecom.TelecomManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/**
 * Bloqueo de aplicaciones durante una sesión de concentración (opcional).
 *
 * Android no permite que una app cierre a otra, así que esto funciona por vigilancia: mientras dura la sesión se
 * consulta cada segundo qué app está en primer plano (requiere «Acceso de uso») y, si es una app bloqueada, se
 * muestra encima una pantalla de aviso (requiere «Mostrar sobre otras apps»; sin él solo se envía una notificación).
 * Es una ayuda para concentrarse, no una barrera: el usuario siempre puede terminar la sesión desde la app.
 */
public class VigilanteService extends Service {
    private static final int ID_AVISO = 3;
    private final Handler h = new Handler(Looper.getMainLooper());
    private Logica lg;
    private String ultimo = "";
    private long ultimaConsulta = 0, ultimaAccion = 0;
    private Set<String> esenciales = new HashSet<String>();

    /** Arranca o detiene el servicio según haya una sesión con bloqueo de apps y el permiso necesario. */
    static void sincronizar(Context c) {
        try {
            boolean necesario = Nucleo.logica(c).vigilancia() != null && Puente.usoConcedido(c);
            Intent i = new Intent(c, VigilanteService.class);
            if (necesario) {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
                else c.startService(i);
            } else {
                c.stopService(i);
            }
        } catch (Exception e) {
            // el sistema puede negar el inicio en segundo plano: la sesión sigue, sin bloqueo de apps
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        lg = Nucleo.logica(this);
        esenciales = calcularEsenciales();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        Lanzador.canales(this);
        PendingIntent abrir = PendingIntent.getActivity(this, 5, new Intent(this, MainActivity.class).putExtra("ruta", "concentracion"),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, Lanzador.CANAL_VIGILANTE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("Concentración en curso")
                .setContentText("Las aplicaciones elegidas están bloqueadas")
                .setOngoing(true)
                .setContentIntent(abrir)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID_AVISO, n, 0x40000000); // FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            else startForeground(ID_AVISO, n);
        } catch (Exception e) {
            stopSelf();
            return START_NOT_STICKY;
        }
        h.removeCallbacks(tick);
        h.post(tick);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        h.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                JSONObject v = lg.vigilancia();
                if (v == null || !Puente.usoConcedido(VigilanteService.this)) {
                    stopForeground(true);
                    stopSelf();
                    return;
                }
                String pkg = primerPlano();
                long ahora = System.currentTimeMillis();
                if (pkg != null && !pkg.isEmpty() && debeBloquear(pkg, v) && ahora - ultimaAccion > 2000) {
                    ultimaAccion = ahora;
                    bloquear(pkg, v);
                }
            } catch (Exception e) {
                // un fallo puntual no debe detener la vigilancia
            }
            h.postDelayed(this, 1000);
        }
    };

    /** App en primer plano: la del último evento de «pasó a primer plano» que haya visto el sistema. */
    private String primerPlano() {
        UsageStatsManager um = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        if (um == null) return ultimo;
        long ahora = System.currentTimeMillis();
        long desde = ultimaConsulta == 0 ? ahora - 60000L : ultimaConsulta - 500L;
        UsageEvents ev = um.queryEvents(desde, ahora);
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev != null && ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) ultimo = e.getPackageName();
        }
        ultimaConsulta = ahora;
        return ultimo;
    }

    private boolean debeBloquear(String pkg, JSONObject v) {
        if (pkg.equals(getPackageName())) return false;
        if ("todas".equals(v.optString("modo"))) return !esenciales.contains(pkg) && !contiene(v.optJSONArray("permitidas"), pkg);
        return contiene(v.optJSONArray("elegidas"), pkg);
    }

    private static boolean contiene(JSONArray a, String pkg) {
        for (int i = 0; a != null && i < a.length(); i++) if (pkg.equals(a.optString(i))) return true;
        return false;
    }

    /** Apps que nunca se bloquean en el modo «todas excepto…»: pantalla de inicio, sistema, teléfono y permisos. */
    private Set<String> calcularEsenciales() {
        Set<String> s = new HashSet<String>();
        s.add("android");
        s.add("com.android.systemui");
        s.add("com.android.phone");
        s.add("com.android.server.telecom");
        s.add("com.android.incallui");
        s.add("com.samsung.android.incallui");
        s.add("com.google.android.permissioncontroller");
        s.add("com.android.permissioncontroller");
        s.add("com.google.android.packageinstaller");
        s.add("com.android.packageinstaller");
        try {
            for (ResolveInfo r : getPackageManager().queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY))
                s.add(r.activityInfo.packageName);
            TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
            if (tm != null && tm.getDefaultDialerPackage() != null) s.add(tm.getDefaultDialerPackage());
        } catch (Exception e) {
            // se usan solo los fijos
        }
        return s;
    }

    private void bloquear(String pkg, JSONObject v) {
        String nombre = pkg;
        try {
            nombre = String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)));
        } catch (Exception e) {
            // se muestra el nombre del paquete
        }
        Intent i = new Intent(this, AppBloqueadaActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("app", nombre).putExtra("fin", v.optLong("fin")).putExtra("objetivo", v.optString("objetivo"));
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            // sin «mostrar sobre otras apps» Android no deja abrir pantallas desde segundo plano: se avisa con una notificación
            Lanzador.aviso(this, "App bloqueada en tu sesión", nombre + " está bloqueada durante «" + v.optString("objetivo") + "».", "concentracion");
            return;
        }
        try {
            startActivity(i);
        } catch (Exception e) {
            Lanzador.aviso(this, "App bloqueada en tu sesión", nombre + " está bloqueada durante «" + v.optString("objetivo") + "».", "concentracion");
        }
    }
}
