package com.bloqueo.reflexion;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.io.OutputStream;
import java.util.List;

/** PDF de reflexiones con el servicio de PDF de Android (paginado, con fecha y título). */
final class PdfReflexiones {
    private static final int ANCHO = 595, ALTO = 842, MARGEN = 52; // A4 en puntos

    private PdfReflexiones() {
    }

    private static TextPaint pincel(float tam, boolean negrita, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(tam);
        p.setColor(color);
        p.setTypeface(Typeface.create(Typeface.SANS_SERIF, negrita ? Typeface.BOLD : Typeface.NORMAL));
        return p;
    }

    private static final class Hoja {
        final PdfDocument doc = new PdfDocument();
        PdfDocument.Page pagina;
        Canvas lienzo;
        float y;
        int numero;
        final TextPaint pie = pincel(9, false, 0xFF777777);

        void nueva() {
            cerrar();
            numero++;
            pagina = doc.startPage(new PdfDocument.PageInfo.Builder(ANCHO, ALTO, numero).create());
            lienzo = pagina.getCanvas();
            y = MARGEN;
        }

        void cerrar() {
            if (pagina == null) return;
            String t = "Página " + numero;
            lienzo.drawText(t, (ANCHO - pie.measureText(t)) / 2f, ALTO - 26, pie);
            doc.finishPage(pagina);
            pagina = null;
        }

        /** Escribe un bloque de texto línea a línea, pasando de página cuando hace falta. */
        void texto(String s, TextPaint p, float interlineado, float despues) {
            if (s == null || s.isEmpty()) return;
            StaticLayout l = StaticLayout.Builder.obtain(s, 0, s.length(), p, ANCHO - 2 * MARGEN)
                    .setLineSpacing(0f, interlineado).setAlignment(Layout.Alignment.ALIGN_NORMAL).build();
            for (int i = 0; i < l.getLineCount(); i++) {
                float alto = l.getLineBottom(i) - l.getLineTop(i);
                if (pagina == null || y + alto > ALTO - MARGEN) nueva();
                int ini = l.getLineStart(i), fin = l.getLineEnd(i);
                while (fin > ini && (s.charAt(fin - 1) == '\n' || s.charAt(fin - 1) == '\r')) fin--;
                lienzo.drawText(s, ini, fin, MARGEN, y + (l.getLineBaseline(i) - l.getLineTop(i)), p);
                y += alto;
            }
            y += despues;
        }
    }

    static void escribir(OutputStream out, List<Exportador.Entrada> entradas) throws Exception {
        Hoja h = new Hoja();
        TextPaint titulo = pincel(18, true, 0xFF111111), fecha = pincel(10.5f, false, 0xFF555555),
                cuerpo = pincel(12, false, 0xFF1A1A1A), cab = pincel(22, true, 0xFF111111);
        try {
            h.nueva();
            if (entradas.size() != 1) {
                h.texto("Reflexiones", cab, 1.1f, 4);
                h.texto(entradas.size() + (entradas.size() == 1 ? " reflexión" : " reflexiones")
                        + " · Exportado el " + Exportador.fechaLarga(System.currentTimeMillis()), fecha, 1.2f, 22);
            }
            for (int i = 0; i < entradas.size(); i++) {
                Exportador.Entrada e = entradas.get(i);
                if (i > 0) {
                    if (h.y > ALTO - MARGEN - 140) h.nueva();
                    else {
                        h.y += 8;
                        Paint linea = new Paint();
                        linea.setColor(0xFFCCCCCC);
                        h.lienzo.drawLine(MARGEN, h.y, ANCHO - MARGEN, h.y, linea);
                        h.y += 20;
                    }
                }
                if (!e.titulo.isEmpty()) h.texto(e.titulo, titulo, 1.15f, 3);
                h.texto(e.fecha, fecha, 1.2f, e.meta.isEmpty() ? 12 : 2);
                if (!e.meta.isEmpty()) h.texto(e.meta, fecha, 1.2f, 12);
                h.texto(e.texto.replace("\r\n", "\n").trim(), cuerpo, 1.3f, 8);
            }
            h.cerrar();
            h.doc.writeTo(out);
        } finally {
            h.doc.close();
        }
    }
}
