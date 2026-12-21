package com.bloqueo.reflexion;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Reflexiones listas para exportar: la misma estructura sirve para el TXT (aquí) y para el PDF (PdfReflexiones). */
final class Exportador {
    private Exportador() {
    }

    static final class Entrada {
        long ts;
        String titulo = "";   // vacío si la reflexión no tiene título
        String fecha = "";
        String meta = "";     // categoría, objetivo y etiquetas
        String texto = "";
        int palabras;
    }

    private static final Locale ES = new Locale("es");

    static String fechaLarga(long ts) {
        return new SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", ES).format(new Date(ts));
    }

    /** Entradas en orden cronológico (de la más antigua a la más nueva). {@code ids} null = todas. */
    static List<Entrada> entradas(JSONObject d, Set<Long> ids) {
        List<Entrada> r = new ArrayList<Entrada>();
        JSONArray rs = d.optJSONArray("reflexiones");
        JSONArray os = d.optJSONArray("objetivos");
        for (int i = 0; rs != null && i < rs.length(); i++) {
            JSONObject x = rs.optJSONObject(i);
            if (x == null || (ids != null && !ids.contains(x.optLong("id")))) continue;
            Entrada e = new Entrada();
            e.ts = x.optLong("ts", x.optLong("id"));
            e.titulo = x.optString("titulo", "").trim();
            e.fecha = fechaLarga(e.ts);
            e.texto = x.optString("texto", "");
            e.palabras = x.optInt("palabras", Logica.contar(e.texto));
            StringBuilder m = new StringBuilder();
            String cat = x.optString("categoria", "").trim();
            if (!cat.isEmpty()) m.append("Categoría: ").append(cat);
            long oid = x.optLong("objetivoId", 0);
            for (int j = 0; oid > 0 && os != null && j < os.length(); j++) {
                JSONObject o = os.optJSONObject(j);
                if (o != null && o.optLong("id") == oid) {
                    if (m.length() > 0) m.append(" · ");
                    m.append("Objetivo: ").append(o.optString("nombre"));
                }
            }
            JSONArray et = x.optJSONArray("etiquetas");
            if (et != null && et.length() > 0) {
                if (m.length() > 0) m.append(" · ");
                for (int j = 0; j < et.length(); j++) m.append(j == 0 ? "" : " ").append('#').append(et.optString(j));
            }
            if (x.optBoolean("favorita")) m.append(m.length() > 0 ? " · " : "").append("Favorita");
            e.meta = m.toString();
            r.add(e);
        }
        Collections.sort(r, new Comparator<Entrada>() {
            @Override
            public int compare(Entrada a, Entrada b) {
                return a.ts < b.ts ? -1 : (a.ts > b.ts ? 1 : 0);
            }
        });
        return r;
    }

    /** Texto plano UTF-8. Incluye fecha y título cuando existen. */
    static byte[] txt(List<Entrada> entradas) {
        StringBuilder sb = new StringBuilder();
        if (entradas.size() != 1) {
            sb.append("Reflexiones · Bloqueo con reflexión\n");
            sb.append("Exportado el ").append(fechaLarga(System.currentTimeMillis())).append('\n');
            sb.append(entradas.size()).append(entradas.size() == 1 ? " reflexión" : " reflexiones").append("\n\n");
        }
        for (int i = 0; i < entradas.size(); i++) {
            Entrada e = entradas.get(i);
            if (i > 0) sb.append("\n----------------------------------------\n\n");
            if (!e.titulo.isEmpty()) sb.append(e.titulo).append('\n');
            sb.append(e.fecha).append('\n');
            if (!e.meta.isEmpty()) sb.append(e.meta).append('\n');
            sb.append('\n').append(e.texto.replace("\r\n", "\n").trim()).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** Nombre de archivo seguro: «reflexion-titulo-20261219.ext» o «reflexiones-20261219.ext». */
    static String nombreArchivo(List<Entrada> entradas, String extension) {
        String dia = new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
        if (entradas.size() == 1) {
            Entrada e = entradas.get(0);
            String base = e.titulo.isEmpty() ? new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date(e.ts)) : Logica.slug(e.titulo);
            return "reflexion-" + base + "-" + dia + "." + extension;
        }
        return "reflexiones-" + dia + "." + extension;
    }
}
