/*
 * relic: ゲーム画面を画面いっぱいに拡大するスクリプト
 *
 * GameActivity が全フレーム（iframe 含む）にドキュメント開始時点で注入する。
 * __RELIC_CONFIG__ は Kotlin 側で JSON に置換される:
 *   mode       … "iframe" | "canvas" | "off"
 *       iframe : トップページ内の一番大きい iframe / canvas を、縦横比を保って拡大（既定）
 *       canvas : iframe を画面サイズに広げ、その中の一番大きい canvas を拡大
 *       off    : 何もしない（通常のページ表示）
 *   origin     … 登録したゲーム URL のオリジン（例 "https://play.games.dmm.co.jp"）
 *   pathPrefix … 登録したゲーム URL のパス。このパスで始まるページだけで動く
 *
 * 判定・拡大の方法は DMM GAMES / FANZA GAMES のページ構造
 * （ゲームページ内の iframe に canvas のゲーム本体）に合わせているが、
 * 同様の構造のサイトならそのまま動く。
 */
(function () {
  'use strict';

  var CFG = __RELIC_CONFIG__;
  var MODE = CFG.mode;
  var MIN_W = 320, MIN_H = 180;
  var TAG = '[relic]';

  if (MODE === 'off') return;

  function onGamePage(loc) {
    return loc.origin === CFG.origin && loc.pathname.indexOf(CFG.pathPrefix) === 0;
  }

  var isTop = window === window.top;
  // 子フレームは、親から「ゲームのページの中」という合図を受け取るまで何もしない
  // （別オリジンの iframe からはトップの URL が見えないため）
  var active = isTop;
  var SIGNAL = 'relic:on-game-page';

  if (isTop) {
    // 登録したゲームのページだけで動かす（ログイン画面などは触らない）
    if (!onGamePage(location)) return;
  } else {
    if (MODE !== 'canvas') return;
    var anc = location.ancestorOrigins;
    if (!anc || anc.length === 0 || anc[anc.length - 1] !== CFG.origin) return;
    window.addEventListener('message', function (e) {
      if (e.source === window.parent && e.data === SIGNAL && !active) {
        active = true;
        tick();
      }
    });
  }

  // canvas モードでは、ゲームのページの中にいるフレームが子フレームへ合図を中継する
  function signalChildren() {
    if (MODE !== 'canvas') return;
    var frames = document.querySelectorAll('iframe');
    for (var i = 0; i < frames.length; i++) {
      try { frames[i].contentWindow.postMessage(SIGNAL, '*'); } catch (e) { /* ignore */ }
    }
  }

  var target = null;       // 拡大対象の要素
  var action = null;       // 'scale' | 'fill'
  var natural = null;      // { w, h } 拡大前のサイズ（CSS px）

  function area(el) { return el.offsetWidth * el.offsetHeight; }

  function largest(selector) {
    var best = null, bestArea = 0;
    var list = document.querySelectorAll(selector);
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      var w = el.offsetWidth, h = el.offsetHeight;
      if (w < MIN_W || h < MIN_H) continue;
      if (w * h > bestArea) { best = el; bestArea = w * h; }
    }
    return best;
  }

  // どの要素をどう扱うか決める
  function pick() {
    if (MODE === 'iframe') {
      // トップのみ: iframe と canvas のうち大きい方を拡大
      var f = largest('iframe, embed, object'), c = largest('canvas');
      var el = (f && c) ? (area(f) >= area(c) ? f : c) : (f || c);
      return el ? { el: el, action: 'scale' } : null;
    }
    // canvas モード: canvas があれば拡大、無ければ iframe を画面いっぱいに広げて中に任せる
    var cv = largest('canvas');
    if (cv) return { el: cv, action: 'scale' };
    var fr = largest('iframe');
    if (fr) return { el: fr, action: 'fill' };
    return null;
  }

  function injectBaseStyle() {
    if (document.getElementById('relic-style')) return;
    var s = document.createElement('style');
    s.id = 'relic-style';
    s.textContent =
      'html, body { background:#000 !important; overflow:hidden !important; margin:0 !important; }' +
      // 対象以外は見えなくする（タッチも拾わない）
      'body * { visibility:hidden !important; }' +
      '[data-relic-target], [data-relic-target] * { visibility:visible !important; }';
    (document.head || document.documentElement).appendChild(s);
  }

  function setImp(el, prop, value) { el.style.setProperty(prop, value, 'important'); }

  // position:fixed を壊す祖先の transform などを無効化
  function neutralizeAncestors(el) {
    for (var p = el.parentElement; p && p !== document.documentElement; p = p.parentElement) {
      setImp(p, 'transform', 'none');
      setImp(p, 'filter', 'none');
      setImp(p, 'perspective', 'none');
      setImp(p, 'contain', 'none');
      setImp(p, 'will-change', 'auto');
    }
  }

  // こちらで付けたスタイルを一時的に外して、ページ本来のサイズを測る。
  // （同期処理なので画面には一瞬も反映されない）
  var OUR_PROPS = ['width', 'height', 'position', 'left', 'top', 'transform', 'transform-origin', 'margin', 'max-width', 'max-height'];
  function measure(el) {
    var saved = OUR_PROPS.map(function (p) {
      return [p, el.style.getPropertyValue(p), el.style.getPropertyPriority(p)];
    });
    var ours = el.hasAttribute('data-relic-w');
    if (ours) OUR_PROPS.forEach(function (p) { el.style.removeProperty(p); });
    var size = { w: el.offsetWidth, h: el.offsetHeight };
    if (ours) saved.forEach(function (s) { if (s[1]) el.style.setProperty(s[0], s[1], s[2]); });
    return size;
  }

  function select(choice) {
    if (target && target !== choice.el) target.removeAttribute('data-relic-target');
    target = choice.el;
    action = choice.action;
    natural = measure(target);
    target.setAttribute('data-relic-target', action);
    injectBaseStyle();
    neutralizeAncestors(target);
    if (action === 'scale') {
      // 元のサイズで固定してから拡大する（% 指定だと fixed にした瞬間に変わるため）
      setImp(target, 'width', natural.w + 'px');
      setImp(target, 'height', natural.h + 'px');
      target.setAttribute('data-relic-w', String(natural.w));
    }
    console.log(TAG, 'target', target.tagName, action, natural.w + 'x' + natural.h, location.href);
  }

  function layout() {
    if (!target) return;
    var vw = window.innerWidth, vh = window.innerHeight;
    if (!vw || !vh) return;
    window.scrollTo(0, 0);

    setImp(target, 'position', 'fixed');
    setImp(target, 'margin', '0');
    setImp(target, 'max-width', 'none');
    setImp(target, 'max-height', 'none');
    setImp(target, 'border', '0');
    setImp(target, 'z-index', '2147483647');

    if (action === 'fill') {
      setImp(target, 'left', '0');
      setImp(target, 'top', '0');
      setImp(target, 'width', vw + 'px');
      setImp(target, 'height', vh + 'px');
      setImp(target, 'transform', 'none');
      return;
    }
    var s = Math.min(vw / natural.w, vh / natural.h);
    setImp(target, 'left', '50%');
    setImp(target, 'top', '50%');
    setImp(target, 'transform-origin', '50% 50%');
    setImp(target, 'transform', 'translate(-50%, -50%) scale(' + s + ')');
  }

  function tick() {
    if (!active || !document.body) return;
    signalChildren();
    var stillValid = target && target.isConnected &&
      target.offsetWidth >= MIN_W && target.offsetHeight >= MIN_H;
    if (!stillValid) {
      if (target) { target.removeAttribute('data-relic-target'); target = null; }
      var choice = pick();
      if (!choice) return;
      select(choice);
    } else if (action === 'scale') {
      // ページ側があとからサイズを変えた場合（属性・style どちらでも）は取り直す
      var now = measure(target);
      if (now.w >= MIN_W && now.h >= MIN_H && (now.w !== natural.w || now.h !== natural.h)) {
        console.log(TAG, 'size changed', natural.w + 'x' + natural.h, '->', now.w + 'x' + now.h);
        select({ el: target, action: action });
      }
    }
    layout();
  }

  window.addEventListener('resize', function () { requestAnimationFrame(tick); });
  document.addEventListener('DOMContentLoaded', tick);
  window.addEventListener('load', tick);
  setInterval(tick, 1000);

  window.__relic = {
    mode: MODE,
    get target() { return target; },
    tick: tick
  };
})();
