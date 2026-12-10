package com.bloqueo.reflexion;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Programa las alarmas del sistema para cada bloqueo o notificación programada. */
final class Planificador {
    private Planificador() {
    }

    static void reprogramar(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            SharedPreferences sp = c.getSharedPreferences("alarmas", Context.MODE_PRIVATE);
            Set<String> anteriores = new HashSet<String>(sp.getStringSet("ids", new HashSet<String>()));
            for (String id : anteriores) am.cancel(pendiente(c, id));

            Set<String> nuevos = new HashSet<String>();
            List<long[]> lista = Nucleo.logica(c).alarmas();
            PendingIntent mostrar = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            for (long[] a : lista) {
                String id = String.valueOf(a[0]);
                am.setAlarmClock(new AlarmManager.AlarmClockInfo(a[1], mostrar), pendiente(c, id));
                nuevos.add(id);
            }
            sp.edit().putStringSet("ids", nuevos).apply();
        } catch (Exception e) {
            // se reintenta la próxima vez que se abra la app
        }
    }

    private static PendingIntent pendiente(Context c, String id) {
        Intent i = new Intent(c, AlarmReceiver.class);
        i.setAction("alarma." + id);
        i.putExtra("id", id);
        int codigo = (int) (Long.parseLong(id) % Integer.MAX_VALUE);
        return PendingIntent.getBroadcast(c, codigo, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
