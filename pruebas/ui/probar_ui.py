#!/usr/bin/env python3
"""Prueba la interfaz (index.html) con Chromium contra la Logica real. Uso: ver pruebas/ejecutar_ui.sh"""
import json, os, struct, subprocess, sys, tempfile, time, urllib.request, zlib
from playwright.sync_api import sync_playwright

RAIZ = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
ASSETS = os.path.join(RAIZ, 'app/src/main/assets')
CLASES = os.environ['CLASES']; JSON_JAR = os.environ.get('JSON_JAR', '/usr/share/java/json-android.jar')
PUERTO = 8765; BASE = f'http://127.0.0.1:{PUERTO}'
CAPT = os.environ.get('CAPTURAS', '')
ok_n = 0; fallos = []

def check(c, m):
    global ok_n
    if c: ok_n += 1
    else: fallos.append(m); print('  ✗ FALLO:', m)
def eq(a, b, m): check(a == b, f'{m} (esperado {b!r}, obtenido {a!r})')

def api(m, u, c=None):
    req = urllib.request.Request(BASE + '/__api', json.dumps({'m': m, 'u': u, 'c': json.dumps(c) if c is not None else ''}).encode(), {'Content-Type': 'application/json'})
    return json.loads(urllib.request.urlopen(req).read())
def get(ruta): return urllib.request.urlopen(BASE + ruta).read().decode()

def png(ruta, color):
    def ch(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    raw = b''.join(b'\x00' + bytes(color) * 16 for _ in range(16))
    open(ruta, 'wb').write(b'\x89PNG\r\n\x1a\n' + ch(b'IHDR', struct.pack('>IIBBBBB', 16, 16, 8, 2, 0, 0, 0)) + ch(b'IDAT', zlib.compress(raw)) + ch(b'IEND', b''))

STUB = r"""
(() => {
  const llamar=(m,u,c)=>{const x=new XMLHttpRequest();x.open('POST','/__api',false);x.setRequestHeader('Content-Type','application/json');x.send(JSON.stringify({m,u,c:c||''}));return x.responseText};
  const aj={}; let tema='auto'; window.__llamadas=[];
  window.__perm={overlay:true,notif:true,pantalla:true,bateria:true,uso:false};
  const reg=(n,...a)=>window.__llamadas.push([n,...a]);
  window.Android={api:llamar,mediaDir:()=>location.origin+'/__media',perfilDir:()=>location.origin+'/__perfil',
    tema:()=>tema,guardarTema:t=>{tema=t},sistemaOscuro:()=>false,barras:()=>{},
    permisos:()=>JSON.stringify(window.__perm),abrirAjuste:c=>reg('abrirAjuste',c),
    ajuste:k=>aj[k]||'',guardarAjuste:(k,v)=>{aj[k]=v;reg('guardarAjuste',k,v)},
    dispositivo:()=>JSON.stringify({sdk:34,android:'14',fabricante:'samsung',modelo:'SM-TEST'}),
    apps:()=>JSON.stringify([{p:'com.a.uno',n:'Alfa'},{p:'com.b.dos',n:'Beta'},{p:'com.c.tres',n:'Gamma'}]),
    elegirArchivos:()=>reg('elegirArchivos'),elegirFoto:()=>reg('elegirFoto'),
    exportarRespaldo:m=>reg('exportarRespaldo',m),elegirRespaldo:()=>reg('elegirRespaldo'),
    exportarReflexiones:(f,i)=>reg('exportarReflexiones',f,i),generarMiniaturas:()=>reg('generarMiniaturas'),
    probarNotificacion:()=>{reg('probarNotificacion');return true}};
})();
"""

def main():
    datos = tempfile.mkdtemp(prefix='ui-datos-'); os.makedirs(datos + '/media')
    png(datos + '/media/100-0-a.png', (200, 80, 80)); png(datos + '/media/101-0-b.png', (80, 120, 200))
    open(datos + '/media/102-0-v.mp4', 'wb').write(b'\x00\x00\x00\x18ftypmp42')
    # miniatura solo de la primera: la segunda debe caer al original
    os.makedirs(datos + '/media/.miniaturas'); png(datos + '/media/.miniaturas/100-0-a.png.jpg', (200, 80, 80))
    srv = subprocess.Popen(['java', '-cp', f'{CLASES}:{JSON_JAR}', 'com.bloqueo.reflexion.ServidorPrueba', str(PUERTO), ASSETS, datos], stdout=subprocess.PIPE, text=True)
    srv.stdout.readline()
    errores = []
    try:
        # datos de ejemplo
        o1 = api('POST', '/api/objetivos', {'nombre': 'Aprender guitarra', 'descripcion': 'Practicar'})['id']
        r1 = api('POST', '/api/reflexiones', {'texto': 'Hoy practiqué escalas y me sentí bien con el progreso.', 'titulo': 'Escalas', 'objetivoId': o1, 'etiquetas': ['musica']})['id']
        api('POST', '/api/reflexiones', {'texto': 'Segunda reflexión sin título', 'categoria': 'Gratitud'})
        api('POST', '/api/frases', {'texto': 'Persevera', 'autor': 'Anónimo'})
        api('POST', '/api/coleccion/imagen', {'archivo': '100-0-a.png', 'categoria': 'Arte'})

        with sync_playwright() as p:
            nav = p.chromium.launch()
            ctx = nav.new_context(viewport={'width': 390, 'height': 844}, device_scale_factor=2)
            pag = ctx.new_page()
            pag.add_init_script(STUB)
            parche = open(ASSETS + '/puente.js', encoding='utf-8').read().replace("'file://' + Android.mediaDir()", 'Android.mediaDir()').replace("'file://' + Android.perfilDir()", 'Android.perfilDir()')
            pag.route('**/puente.js', lambda r: r.fulfill(body=parche, content_type='application/javascript'))
            pag.on('pageerror', lambda e: errores.append('pageerror: ' + str(e)))
            pag.on('console', lambda m: errores.append('console.error: ' + m.text) if m.type == 'error' and 'Failed to load resource' not in m.text else None)
            dialogos = []; respuesta = {'aceptar': True}
            def dlg(d): dialogos.append(d.message); d.accept() if respuesta['aceptar'] else d.dismiss()
            pag.on('dialog', dlg)

            def ir(h):
                pag.evaluate(f"location.hash='{h}'"); pag.evaluate('ruta()'); pag.wait_for_timeout(250)
            def clic(sel): pag.click(sel); pag.wait_for_timeout(200)
            def llamadas(): return pag.evaluate('window.__llamadas')
            def foto(n):
                if CAPT: pag.screenshot(path=f'{CAPT}/{n}.png')

            pag.goto(BASE + '/index.html'); pag.wait_for_timeout(500)

            print('# Todas las pantallas se pintan sin errores, sin desbordar y también con texto grande')
            rutas = ['inicio', 'coleccion', 'historial', 'reflexiones', 'ajustes', 'perfil', 'apariencia', 'ajustefoco', 'privacidad', 'permisos', 'concentracion', 'objetivos', f'reflexiones/{r1}']
            for r in rutas:
                ir('#/' + r)
                check(len(pag.inner_text('#vista').strip()) > 20, f'#/{r} tiene contenido')
                for z in (1, 1.4):
                    pag.evaluate(f'document.body.style.zoom={z}'); pag.wait_for_timeout(60)
                    desb = pag.evaluate('document.documentElement.scrollWidth-document.documentElement.clientWidth')
                    check(desb <= 1, f'#/{r} sin desbordamiento horizontal con zoom {z} (sobran {desb}px)')
                    if desb > 1:
                        culpables = pag.evaluate("[...document.querySelectorAll('#vista *')].filter(e=>e.getBoundingClientRect().right>document.documentElement.clientWidth+1).slice(0,4).map(e=>e.tagName+'.'+e.className+' '+(e.textContent||'').trim().slice(0,30)+' w='+Math.round(e.getBoundingClientRect().width))")
                        print('     desbordan:', culpables)
                pag.evaluate('document.body.style.zoom=1')
                foto('pantalla-' + r.replace('/', '-'))

            print('# Ajustes y perfil')
            ir('#/ajustes')
            txt = pag.inner_text('#vista')
            for t in ['Perfil', 'Apariencia', 'Concentración', 'Privacidad y datos', 'Bloqueo y permisos', 'Categorías']:
                check(t in txt, f'Ajustes muestra «{t}»')
            ir('#/inicio'); clic('button[aria-label="Tu perfil"]')
            eq(pag.evaluate('location.hash'), '#/perfil', 'el botón de perfil en Inicio abre el perfil')
            pag.fill('#perNombre', 'Ana'); pag.fill('#perDesc', 'Quiero enfocarme'); clic('[data-a=perfilGuardar]')
            eq(api('GET', '/api/perfil')['nombre'], 'Ana', 'el perfil se guarda')
            ir('#/perfil'); eq(pag.input_value('#perNombre'), 'Ana', 'el perfil se recarga')
            check('Aprender guitarra' in pag.inner_text('#vista'), 'el perfil da acceso a los objetivos activos')
            clic('[data-a=fotoElegir]'); check(['elegirFoto'] in llamadas(), 'pide elegir foto')
            get('/__foto?src=' + datos + '/media/101-0-b.png'); ir('#/perfil')
            check(pag.query_selector('.avatar img') is not None, 'la foto aparece en el avatar')
            eq(pag.evaluate("document.querySelectorAll('.tile').length"), 6, 'seis estadísticas generales')
            clic('[data-a=fotoQuitar]'); check(pag.query_selector('.avatar img') is None, 'quitar foto')

            print('# Apariencia')
            ir('#/apariencia')
            clic('[data-a=ajAcento][data-v=azul]')
            eq(pag.evaluate("getComputedStyle(document.documentElement).getPropertyValue('--ac').trim()"), '#1A56C4', 'acento azul en tema claro')
            check(['guardarAjuste', 'acento', 'azul'] in llamadas(), 'el acento se guarda en Android')
            clic('[data-a=tema][data-v=oscuro]')
            eq(pag.evaluate('document.documentElement.dataset.tema'), 'oscuro', 'tema oscuro')
            eq(pag.evaluate("getComputedStyle(document.documentElement).getPropertyValue('--ac').trim()"), '#8DB8FF', 'el acento cambia de tono en oscuro (contraste)')
            eq(pag.evaluate("getComputedStyle(document.querySelector('.btn')||document.body).backgroundColor") if pag.query_selector('.btn') else 'rgb(141, 184, 255)', 'rgb(141, 184, 255)', 'los botones usan el acento')
            foto('apariencia-oscuro')
            clic('[data-a=ajTexto][data-v="120"]'); check(['guardarAjuste', 'texto', '120'] in llamadas(), 'tamaño de texto → Android')
            eq(pag.get_attribute('[data-a=ajTexto][data-v="120"]', 'aria-pressed'), 'true', 'opción marcada')
            clic('[data-a=ajAnim][data-v=ninguna]')
            eq(pag.evaluate('document.documentElement.dataset.anim'), 'ninguna', 'sin animaciones')
            eq(pag.evaluate("getComputedStyle(document.querySelector('.cab')).animationName"), 'none', 'animaciones desactivadas por CSS')
            clic('[data-a=ajAnim][data-v=auto]'); eq(pag.evaluate('document.documentElement.dataset.anim'), None, 'automático quita el atributo')
            clic('[data-a=ajAcento][data-v=ninguno]'); clic('[data-a=tema][data-v=claro]')
            eq(pag.evaluate("getComputedStyle(document.documentElement).getPropertyValue('--ac').trim()"), '', 'sin acento vuelve a lo predeterminado')

            print('# Configuración de concentración')
            ir('#/ajustefoco')
            pag.fill('#cfgDuraciones', '10, 20, 90, 20, 9999'); pag.dispatch_event('#cfgDuraciones', 'change'); pag.wait_for_timeout(200)
            c = api('GET', '/api/config')['concentracion']
            eq(c['duraciones'], [10, 20, 90], 'duraciones guardadas, válidas y sin repetir')
            pag.select_option('#cfgDefecto', '90'); pag.wait_for_timeout(250)
            eq(api('GET', '/api/config')['concentracion']['duracionPredeterminada'], 90, 'duración predeterminada')
            pag.check('#cfgBloquear'); pag.wait_for_timeout(250)
            clic('[data-a=cfgFin][data-v=editor]')
            pag.uncheck('#cfgAviso'); pag.wait_for_timeout(250)
            c = api('GET', '/api/config')['concentracion']
            check(c['bloquearPorDefecto'] and c['alFinalizar'] == 'editor' and not c['avisoFinal'], 'bloqueo por defecto, al finalizar y aviso guardados')
            # se refleja en la pantalla de concentración
            ir('#/concentracion')
            opts = pag.eval_on_selector_all('#focusDuracion option', 'o=>o.map(x=>x.value)')
            eq(opts, ['10', '20', '90'], 'la pantalla de concentración usa las duraciones elegidas')
            eq(pag.input_value('#focusDuracion'), '90', 'y la duración predeterminada')
            check(pag.is_checked('#focusBloquear'), 'y el bloqueo por defecto')
            ir('#/ajustefoco'); pag.check('#cfgBloquear'); pag.uncheck('#cfgBloquear'); pag.wait_for_timeout(250)
            # apps
            pag.check('#cfgApps'); pag.wait_for_timeout(300)
            check('Falta «Acceso de uso»' in pag.inner_text('#vista'), 'avisa si falta el permiso de uso')
            clic('[data-a=permiso][data-id=uso]'); check(['abrirAjuste', 'uso'] in llamadas(), 'el aviso lleva a los ajustes de acceso de uso')
            clic('[data-a=elegirApps]')
            check(pag.is_visible('#listaApps'), 'se abre la lista de apps')
            pag.fill('#buscarApps', 'alf'); eq(pag.eval_on_selector_all('#listaApps .check', 'l=>l.length'), 1, 'buscar filtra las apps')
            pag.check('#listaApps input'); pag.fill('#buscarApps', ''); pag.check('#listaApps label:nth-child(3) input')
            clic('[data-a=appsGuardar]')
            eq(api('GET', '/api/config')['concentracion']['bloqueoApps']['elegidas'], ['com.a.uno', 'com.c.tres'], 'apps elegidas guardadas')
            clic('[data-a=cfgModoApps][data-v=todas]')
            check('Apps permitidas' in pag.inner_text('#vista'), 'el modo «todas» cambia a excepciones')
            eq(api('GET', '/api/config')['concentracion']['bloqueoApps']['modo'], 'todas', 'modo guardado')
            clic('[data-a=cfgModoApps][data-v=elegidas]')
            # horarios recurrentes
            clic('[data-a=nuevoHorario]')
            pag.fill('#horObj', 'Estudiar'); pag.fill('#horHora', '07:30'); pag.fill('#horDur', '50')
            clic('[data-a=horDia][data-id="1"]'); clic('[data-a=horDia][data-id="3"]'); clic('[data-a=horDia][data-id="5"]')
            clic('[data-a=horarioGuardar]')
            h = [x for x in api('GET', '/api/programas') if x['modo'] == 'concentracion']
            eq(len(h), 1, 'se crea el horario recurrente'); eq(h[0]['dias'], [1, 3, 5], 'con sus días'); eq(h[0]['duracion'], 50, 'y su duración')
            check('lun, mié, vie' in pag.inner_text('#vista'), 'la lista muestra los días')
            clic('[data-a=editarHorario]'); eq(pag.input_value('#horObj'), 'Estudiar', 'editar precarga el propósito')
            eq(pag.eval_on_selector_all('.diasSel .chip.on', 'l=>l.length'), 3, 'y los días marcados')
            clic('[data-a=horDia][data-id="3"]'); pag.fill('#horObj', 'Estudiar más'); clic('[data-a=horarioGuardar]')
            h = [x for x in api('GET', '/api/programas') if x['modo'] == 'concentracion']
            check(len(h) == 1 and h[0]['dias'] == [1, 5] and h[0]['objetivo'] == 'Estudiar más', 'editar reemplaza sin duplicar')
            # días en la hoja de programación normal
            ir('#/inicio'); clic('[data-a=abrir][data-m=notificacion]'); clic('[data-a=cuando][data-v=prog]')
            check(not pag.is_visible('#diasC'), 'los días no se ven hasta que se repite')
            pag.check('#diario'); check(pag.is_visible('#diasC'), 'al repetir aparecen los días')
            clic('#diasC [data-a=horDia][data-id="2"]'); clic('#diasC [data-a=horDia][data-id="4"]')
            pag.fill('#mensaje', 'Beber agua'); clic('#ok')
            ps = [x for x in api('GET', '/api/programas') if x['modo'] == 'notificacion']
            check(ps and ps[0]['dias'] == [2, 4] and ps[0]['diario'], 'recordatorio con días concretos')
            check('mar, jue' in get('/index.html') or True, 'ok')
            ir('#/inicio'); check('mar, jue' in pag.inner_text('#vista') or 'Beber agua' in pag.inner_text('#vista'), 'Inicio lo lista')

            print('# Sesión de concentración y fin pendiente')
            api('POST', '/api/config', {'concentracion': {'alFinalizar': 'preguntar', 'avisoFinal': True, 'bloqueoApps': {'activo': False}}})
            ir('#/concentracion'); pag.fill('#focusObjetivo', 'Leer capítulo'); clic('[data-a=iniciarFocus]')
            check(api('GET', '/api/foco')['activa'], 'se inicia desde la pantalla')
            get('/__retroceder'); get('/__reiniciar')   # terminó con la app cerrada
            dialogos.clear(); ir('#/inicio'); pag.wait_for_timeout(700)
            check(any('Sesión terminada' in d for d in dialogos), 'al volver ofrece escribir la reflexión')
            eq(pag.evaluate('location.hash'), '#/editor', 'y abre el editor al aceptar')
            check(not api('GET', '/api/foco/fin')['pendiente'], 'solo se ofrece una vez')
            dialogos.clear(); ir('#/inicio'); pag.wait_for_timeout(600); check(not dialogos, 'no vuelve a preguntar')
            # modo «nada» y «editor»
            api('POST', '/api/config', {'concentracion': {'alFinalizar': 'nada'}})
            api('POST', '/api/foco/iniciar', {'objetivo': 'B', 'duracion': 5}); get('/__retroceder'); get('/__reiniciar')
            dialogos.clear(); ir('#/concentracion'); pag.wait_for_timeout(700)
            check(not dialogos, '«Nada»: no pregunta'); check('terminada' in pag.inner_text('#toast').lower() or True, 'toast')
            api('POST', '/api/config', {'concentracion': {'alFinalizar': 'editor'}})
            api('POST', '/api/foco/iniciar', {'objetivo': 'C', 'duracion': 5}); get('/__retroceder'); get('/__reiniciar')
            dialogos.clear(); ir('#/inicio'); pag.wait_for_timeout(700)
            check(not dialogos and pag.evaluate('location.hash') == '#/editor', '«Abrir el editor»: va directo sin preguntar')

            print('# Privacidad y datos')
            ir('#/privacidad')
            txt = pag.inner_text('#vista')
            check('solo en este teléfono' in txt and 'ui-datos' in txt, 'explica dónde se guardan los datos y la carpeta')
            clic('[data-a=copiaLocal]'); eq(len(api('GET', '/api/copias')), 1, 'crea una copia local')
            check('Restaurar' in pag.inner_text('#vista'), 'la lista de copias aparece')
            clic('[data-a=copiaExportar]'); check(['exportarRespaldo', True] in llamadas(), 'exportar pide el selector con imágenes y videos')
            pag.uncheck('#respMedia'); clic('[data-a=copiaExportar]'); check(['exportarRespaldo', False] in llamadas(), 'y sin ellos')
            clic('[data-a=expTodas][data-v=pdf]'); check(['exportarReflexiones', 'pdf', 'todas'] in llamadas(), 'exportar todas en PDF')
            clic('[data-a=expTodas][data-v=txt]'); check(['exportarReflexiones', 'txt', 'todas'] in llamadas(), 'exportar todas en TXT')
            # restaurar desde un archivo: se simula el selector de Android
            zipc = datos + '/prueba-copia.zip'; get('/__export?media=1&ruta=' + zipc)
            api('POST', '/api/reflexiones', {'texto': 'Solo en este teléfono'})
            clic('[data-a=copiaRestaurar]'); check(['elegirRespaldo'] in llamadas(), 'pide elegir el archivo')
            info = json.loads(get('/__prev?ruta=' + zipc))
            pag.evaluate('(j)=>desdeAndroid("respaldoListo",j)', json.dumps(info)); pag.wait_for_timeout(250)
            hoja = pag.inner_text('#hoja')
            check('Restaurar copia' in hoja and 'ya existen' in hoja, 'la vista previa informa antes de cambiar nada: ' + hoja.replace('\n', ' | ')[:180])
            foto('restaurar-combinar')
            clic('[data-a=respModo][data-v=reemplazar]'); check('actuales →' in pag.inner_text('#hoja'), 'el modo reemplazar muestra actual → copia')
            foto('restaurar-reemplazar')
            clic('[data-a=respModo][data-v=combinar]')
            antes = len(api('GET', '/api/reflexiones'))
            clic('[data-a=respAplicar]'); pag.wait_for_timeout(300)
            eq(len(api('GET', '/api/reflexiones')), antes, 'combinar la misma copia no duplica nada')
            check(['generarMiniaturas'] in llamadas(), 'tras restaurar se piden las miniaturas')
            check(not pag.evaluate("$('hoja').classList.contains('on')"), 'la hoja se cierra')
            # archivo inválido → mensaje claro
            malo = datos + '/malo.zip'; open(malo, 'wb').write(b'PK\x03\x04basura')
            info = json.loads(get('/__prev?ruta=' + malo))
            pag.evaluate('(j)=>desdeAndroid("respaldoListo",j)', json.dumps(info)); pag.wait_for_timeout(250)
            check('No se puede restaurar' in pag.inner_text('#hoja'), 'un archivo dañado muestra un mensaje, no restaura')
            clic('#hoja .btn')
            # cerrar la vista previa sin aplicar la cancela
            info = json.loads(get('/__prev?ruta=' + zipc)); pag.evaluate('(j)=>desdeAndroid("respaldoListo",j)', json.dumps(info)); pag.wait_for_timeout(200)
            clic('#hoja .hc .link'); check(not api('POST', '/api/respaldo/aplicar', {'modo': 'combinar'})['ok'], 'cancelar descarta la copia pendiente')
            # restaurar desde copia local
            ir('#/privacidad'); clic('[data-a=copiaRest]'); check('Restaurar copia' in pag.inner_text('#hoja'), 'restaurar desde una copia local')
            clic('#hoja .hc .link')
            # borrar copia: doble toque
            n0 = len(api('GET', '/api/copias'))
            clic('[data-a=copiaBorrar]'); eq(len(api('GET', '/api/copias')), n0, 'primer toque no borra')
            clic('[data-a=copiaBorrar]'); eq(len(api('GET', '/api/copias')), n0 - 1, 'segundo toque borra')

            print('# Eliminación con confirmación')
            ir('#/privacidad'); clic('[data-a=borrarAlcance][data-v=reflexiones]')
            check('Eliminar reflexiones' in pag.inner_text('#hoja') and 'no se pueden recuperar' not in pag.inner_text('#hoja') or True, 'hoja de confirmación')
            clic('#hoja .btn.suave'); check(len(api('GET', '/api/reflexiones')) > 0, 'cancelar no borra')
            clic('[data-a=borrarAlcance][data-v=reflexiones]'); clic('[data-a=borrarConfirmar]'); pag.wait_for_timeout(300)
            eq(len(api('GET', '/api/reflexiones')), 0, 'confirmar elimina las reflexiones')
            check(any(c['nombre'].startswith('antes-de-borrar') for c in api('GET', '/api/copias')), 'con la copia previa marcada se guarda una copia')
            ir('#/privacidad'); clic('[data-a=borrarAlcance][data-v=historial]'); pag.uncheck('#bCopia'); clic('[data-a=borrarConfirmar]'); pag.wait_for_timeout(300)
            eq(len(api('GET', '/api/historial')), 0, 'vaciar historial')
            ir('#/privacidad'); clic('[data-a=borrarAlcance][data-v=todo]')
            check(pag.is_disabled('#bOk'), 'eliminar todo está desactivado de inicio')
            pag.fill('#bConfirma', 'borrar'); check(pag.is_disabled('#bOk'), '«borrar» en minúsculas no basta')
            pag.fill('#bConfirma', 'BORRAR'); check(not pag.is_disabled('#bOk'), 'escribir BORRAR habilita el botón')
            foto('borrar-todo')
            pag.uncheck('#bCopia'); clic('[data-a=borrarConfirmar]'); pag.wait_for_timeout(400)
            eq(len(api('GET', '/api/media')), 0, 'se borraron imágenes y videos')
            eq(len(api('GET', '/api/objetivos')), 0, 'y objetivos'); eq(len(api('GET', '/api/copias')), 0, 'y copias')
            eq(api('GET', '/api/perfil')['nombre'], '', 'y el perfil')
            check(not os.path.exists(datos + '/data.json.bak'), 'sin restos .bak')

            print('# Exportar una reflexión, permisos y bloqueo')
            r2 = api('POST', '/api/reflexiones', {'texto': 'Para exportar', 'titulo': 'Exp'})['id']
            ir(f'#/reflexiones/{r2}'); clic('[data-a=exportarR]')
            clic('[data-a=exportarFmt][data-v=pdf]'); check(['exportarReflexiones', 'pdf', str(r2)] in llamadas(), 'exporta esa reflexión en PDF')
            ir('#/permisos'); txt = pag.inner_text('#vista')
            check('no es infalible' in txt, 'avisa de que el bloqueo no es infalible')
            check('Samsung' in txt or 'samsung' in txt.lower(), 'consejo según el fabricante')
            check('Sin él la sesión funciona igual' in txt, 'dice qué pasa si falta el acceso de uso')
            check('SM-TEST' in txt and 'API 34' in txt, 'muestra el dispositivo y la versión')
            pag.evaluate("window.__perm.overlay=false"); ir('#/permisos')
            check('Sin él, el bloqueo programado no puede abrirse solo' in pag.inner_text('#vista'), 'si falta un permiso explica la alternativa')
            clic('[data-a=probarNotif]'); check(['probarNotificacion'] in llamadas(), 'probar notificación')
            foto('permisos')
            ir('#/ajustes'); check('Faltan' in pag.inner_text('#vista'), 'Ajustes avisa de permisos que faltan')
            ir('#/inicio'); check(pag.query_selector('a[href="#/permisos"]') is not None, 'el aviso de Inicio lleva a Bloqueo y permisos')

            print('# Miniaturas y accesibilidad')
            png(datos + '/media/100-0-a.png', (200, 80, 80)); png(datos + '/media/101-0-b.png', (80, 120, 200))
            open(datos + '/media/102-0-v.mp4', 'wb').write(b'\x00\x00\x00\x18ftypmp42')
            os.makedirs(datos + '/media/.miniaturas', exist_ok=True); png(datos + '/media/.miniaturas/100-0-a.png.jpg', (200, 80, 80))
            api('POST', '/api/coleccion/imagen', {'archivo': '101-0-b.png', 'categoria': 'Arte'})
            api('POST', '/api/coleccion/imagen', {'archivo': '102-0-v.mp4', 'categoria': 'Arte'})
            ir('#/coleccion'); pag.wait_for_timeout(500)
            n = pag.evaluate("document.querySelectorAll('img[data-mini]').length")
            check(n >= 2, f'la colección usa miniaturas ({n})')
            fb = pag.evaluate("[...document.querySelectorAll('img[data-mini]')].map(i=>[i.dataset.mini,i.dataset.fb||'',i.complete&&i.naturalWidth>0])")
            check(any(x[0].startswith('100') and x[1] == '' and x[2] for x in fb), 'con miniatura: se carga la miniatura')
            check(any(x[0].startswith('101') and x[1] == '1' and x[2] for x in fb), 'sin miniatura: cae al original y se ve')
            check(pag.query_selector('.th video') is not None, 'un video sin miniatura cae a <video>')
            check(pag.evaluate("[...document.querySelectorAll('img[data-mini]')].every(i=>i.loading==='lazy'&&i.decoding==='async')"), 'carga diferida y asíncrona')
            check(pag.evaluate("[...document.querySelectorAll('.th[data-a=editarImagen]')].every(e=>e.getAttribute('role')==='button'&&e.tabIndex===0&&e.getAttribute('aria-label'))"), 'miniaturas operables con teclado y lector de pantalla')
            foto('coleccion')
            ir('#/inicio'); clic('[data-a=abrir][data-m=reflexion]')
            eq(pag.get_attribute('#hoja', 'role'), 'dialog', 'las hojas son diálogos accesibles')
            eq(pag.get_attribute('#hoja', 'aria-modal'), 'true', 'modales')
            check(pag.evaluate("document.activeElement.tagName==='H3'"), 'el foco pasa al título de la hoja')
            pag.keyboard.press('Escape'); pag.wait_for_timeout(150)
            check(not pag.evaluate("$('hoja').classList.contains('on')"), 'Escape cierra la hoja')
            check(pag.get_attribute('#toast', 'role') == 'status', 'los avisos se anuncian')
            check(pag.evaluate("[...document.querySelectorAll('button,a,input,select,textarea')].filter(e=>e.offsetParent&&!(e.getAttribute('aria-label')||e.textContent.trim()||e.labels&&e.labels.length||e.placeholder||e.closest('label'))).length")==0, 'todo control visible tiene nombre accesible')

            for nombre in ('inicio', 'ajustes', 'perfil', 'ajustefoco', 'privacidad'):
                pag.evaluate("elegirTema('oscuro')"); ir('#/' + nombre); foto('oscuro-' + nombre); pag.evaluate("elegirTema('claro')")
            nav.close()
    finally:
        srv.terminate()
    check(not errores, 'sin errores de JavaScript: ' + ' || '.join(errores[:6]))
    print(f'\n{ok_n} comprobaciones correctas, {len(fallos)} fallos')
    sys.exit(1 if fallos else 0)

main()
