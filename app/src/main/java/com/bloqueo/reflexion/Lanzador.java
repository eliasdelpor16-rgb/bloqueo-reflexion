package com.bloqueo.reflexion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/** Abre la pantalla de bloqueo y muestra notificaciones. */
final class Lanzador {
    static final String CANAL_MENSAJES = "mensajes";
    static final String CANAL_BLOQUEO = "bloqueo";
    static final String CANAL_VIGILANTE = "vigilante";
    static final int AVISO_BLOQUEO = 2;

    private Lanzador() {
    }

    private static NotificationManager gestor(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    static void canales(Context c) {
        NotificationManager nm = gestor(c);
        nm.createNotificationChannel(new NotificationChannel(CANAL_MENSAJES, "Mensajes", NotificationManager.IMPORTANCE_HIGH));
        NotificationChannel b = new NotificationChannel(CANAL_BLOQUEO, "Bloqueo", NotificationManager.IMPORTANCE_HIGH);
        b.setSound(null, null);
        nm.createNotificationChannel(b);
        NotificationChannel v = new NotificationChannel(CANAL_VIGILANTE, "Concentración en curso", NotificationManager.IMPORTANCE_LOW);
        v.setSound(null, null);
        nm.createNotificationChannel(v);
    }

    /** Muestra un mensaje del usuario como notificación. Devuelve false si no se pudo. */
    static boolean notificar(Context c, String mensaje) {
        return aviso(c, "Recordatorio", mensaje, "");
    }

    /** Notificación con título propio; al tocarla se abre la app en la ruta indicada (si es válida). */
    static boolean aviso(Context c, String titulo, String mensaje, String ruta) {
        try {
            NotificationManager nm = gestor(c);
            if (!nm.areNotificationsEnabled()) return false;
            canales(c);
            int id = (int) (System.currentTimeMillis() % 100000) + 10;
            Intent destino = new Intent(c, MainActivity.class);
            if (ruta != null && !ruta.isEmpty()) destino.putExtra("ruta", ruta);
            PendingIntent abrir = PendingIntent.getActivity(c, id, destino,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(c, CANAL_MENSAJES)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(titulo)
                    .setContentText(mensaje)
                    .setStyle(new Notification.BigTextStyle().bigText(mensaje))
                    .setAutoCancel(true)
                    .setContentIntent(abrir)
                    .build();
            nm.notify(id, n);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Abre el bloqueo. Primero lo intenta directamente (funciona con la app abierta o con el permiso
     * "mostrar sobre otras apps") y deja además una notificación de pantalla completa como respaldo.
     */
    static void lanzar(Context c) {
        Intent i = new Intent(c, LockActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            c.startActivity(i);
        } catch (Exception e) {
            // si el sistema lo bloquea, queda la notificación
        }
        try {
            canales(c);
            PendingIntent pi = PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Notification n = new Notification.Builder(c, CANAL_BLOQUEO)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Bloqueo activo")
                    .setContentText("Toca para continuar")
                    .setCategory(Notification.CATEGORY_ALARM)
                    .setFullScreenIntent(pi, true)
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
            gestor(c).notify(AVISO_BLOQUEO, n);
        } catch (Exception e) {
            // sin permiso de notificaciones no se muestra
        }
    }

    static void quitarAviso(Context c) {
        try {
            gestor(c).cancel(AVISO_BLOQUEO);
        } catch (Exception e) {
            // nada
        }
    }
}
