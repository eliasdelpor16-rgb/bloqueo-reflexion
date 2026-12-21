/* Conexión entre las pantallas (HTML) y la app Android.
   Si cambias el diseño, normalmente no necesitas tocar este archivo. */
function api(url, metodo, cuerpo) {
  const r = Android.api(metodo || 'GET', url, cuerpo ? JSON.stringify(cuerpo) : '');
  return Promise.resolve(JSON.parse(r));
}
function mediaUrl(nombre) {
  return 'file://' + Android.mediaDir() + '/' + encodeURIComponent(nombre);
}
/* Miniatura (carpeta .miniaturas, la crea la app en segundo plano). Si aún no existe, la página usa el original. */
function miniUrl(nombre) {
  return 'file://' + Android.mediaDir() + '/.miniaturas/' + encodeURIComponent(nombre) + '.jpg';
}
function perfilUrl(nombre) {
  return 'file://' + Android.perfilDir() + '/' + encodeURIComponent(nombre);
}

/* ---------- Apariencia: tema, color de acento y animaciones (el tamaño de texto lo aplica Android) ---------- */
function ajusteGet(clave, defecto) {
  try { return Android.ajuste(clave) || defecto; } catch (e) { return defecto; }
}
function ajusteSet(clave, valor) {
  try { Android.guardarAjuste(clave, valor); } catch (e) { /* sin puente */ }
}
/* [color en tema claro, color en tema oscuro]. Todos superan 5:1 de contraste con el texto que llevan encima. */
const ACENTOS = {
  azul: ['#1A56C4', '#8DB8FF'], verde: ['#17753F', '#6FD39B'], rojo: ['#B3261E', '#FF8A80'],
  violeta: ['#6A3FD0', '#B39DFF'], naranja: ['#9A5200', '#FFB454']
};
function aplicarApariencia() {
  const r = document.documentElement, oscuro = r.dataset.tema === 'oscuro';
  const c = ACENTOS[ajusteGet('acento', 'ninguno')];
  let st = document.getElementById('estilo-apariencia');
  if (!st) { st = document.createElement('style'); st.id = 'estilo-apariencia'; r.appendChild(st); }
  const col = c ? c[oscuro ? 1 : 0] : '';
  st.textContent =
    (c ? `:root[data-tema]{--ac:${col};--ac-tx:${oscuro ? '#000' : '#fff'};--on:${col};--ic:${col}}` : '') +
    'html[data-anim=ninguna] *,html[data-anim=ninguna] *::before,html[data-anim=ninguna] *::after{animation:none!important;transition:none!important;scroll-behavior:auto!important}' +
    'html[data-anim=reducida] .foto,html[data-anim=reducida] .cuerpo{animation:none!important}' +
    'html[data-anim=reducida] *{transition-duration:.15s!important}' +
    '@media (prefers-reduced-motion:reduce){html:not([data-anim]) .cuerpo,html:not([data-anim]) .foto{animation:none!important}}';
  const an = ajusteGet('anim', 'auto');
  if (an === 'auto') delete r.dataset.anim; else r.dataset.anim = an;
}

/* Tema: 'auto' sigue al celular; 'claro' u 'oscuro' lo fuerzan. */
function temaGuardado() {
  try { return Android.tema(); } catch (e) { return 'auto'; }
}
function esOscuro() {
  const t = temaGuardado();
  return t === 'oscuro' || (t !== 'claro' && Android.sistemaOscuro());
}
function aplicarTema() {
  const o = esOscuro();
  document.documentElement.dataset.tema = o ? 'oscuro' : 'claro';
  try { Android.barras(o); } catch (e) { /* sin barras que pintar */ }
  aplicarApariencia();
}
function elegirTema(t) {
  Android.guardarTema(t);
  aplicarTema();
}
aplicarTema();
