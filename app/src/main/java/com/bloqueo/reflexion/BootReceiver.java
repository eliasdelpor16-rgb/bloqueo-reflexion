package com.bloqueo.reflexion;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Vuelve a programar las alarmas cuando algo las puede haber descuadrado: reinicio del teléfono, actualización de la app
 * o cambio de hora o de zona horaria (las horas programadas son horas «de pared»).
 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String accion = intent == null ? "" : String.valueOf(intent.getAction());
        Planificador.reprogramar(context);
        boolean cambioDeHora = Intent.ACTION_TIME_CHANGED.equals(accion) || Intent.ACTION_TIMEZONE_CHANGED.equals(accion);
        if (!cambioDeHora && Nucleo.logica(context).bloqueoActivo()) Lanzador.lanzar(context);
        VigilanteService.sincronizar(context);
    }
}
