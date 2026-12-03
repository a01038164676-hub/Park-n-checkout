/*
 * PNC 지도 모듈: 네이버 / 구글 지도를 같은 방식으로 쓰기 위한 얇은 어댑터
 *   PNCMap.create(provider, cfg, element, center, zoom, { onAuthFail })  -> Promise<adapter>
 *   adapter.onIdle(cb), adapter.bounds(), adapter.center(), adapter.setView(lat, lng, zoom)
 *   adapter.addMarker({ lat, lng, html, zIndex, onClick }) -> { setHtml(html), remove() }
 *   PNCMap.watchTiles(element, ms) -> Promise<boolean>  (지도 그림이 실제로 그려졌는지)
 *
 * 스크립트는 공식 문서대로 callback 파라미터로 "준비 완료" 시점을 받습니다.
 */
(function () {
  "use strict";

  const LOAD_TIMEOUT_MS = 12000;

  function fail(reason, message) {
    const e = new Error(message);
    e.reason = reason;
    return e;
  }

  function loadWithCallback(src, callbackName) {
    return new Promise((resolve, reject) => {
      let done = false;
      const finish = (fn, arg) => { if (!done) { done = true; clearTimeout(timer); fn(arg); } };
      const timer = setTimeout(() => finish(reject, fail("timeout", "지도 스크립트가 " + (LOAD_TIMEOUT_MS / 1000) + "초 안에 준비되지 않았습니다.")), LOAD_TIMEOUT_MS);
      window[callbackName] = () => finish(resolve);
      const s = document.createElement("script");
      s.src = src;
      s.async = true;
      s.onerror = () => finish(reject, fail("script", "지도 스크립트를 내려받지 못했습니다. 인터넷 연결이나 광고 차단 확장 프로그램을 확인하세요."));
      document.head.appendChild(s);
    });
  }

  // ------------------------------------------------------------ 네이버
  async function createNaver(cfg, el, center, zoom, hooks) {
    const id = (cfg.naverMapClientId || "").trim();
    if (!id) throw fail("config", "네이버 지도 Client ID 가 비어 있습니다 (pnc-secret.yml 의 pnc.naver.client-id).");
    const param = cfg.naverMapKeyParam === "ncpClientId" ? "ncpClientId" : "ncpKeyId";
    window.navermap_authFailure = function () { if (hooks.onAuthFail) hooks.onAuthFail(); };
    await loadWithCallback("https://oapi.map.naver.com/openapi/v3/maps.js?" + param + "=" + encodeURIComponent(id)
      + "&callback=__pncNaverReady", "__pncNaverReady");
    const nm = window.naver && window.naver.maps;
    if (!nm || typeof nm.Map !== "function") throw fail("init", "네이버 지도 스크립트는 받았지만 지도 기능을 찾지 못했습니다.");

    const map = new nm.Map(el, {
      center: new nm.LatLng(center.lat, center.lng),
      zoom: zoom,
      zoomControl: true,
      zoomControlOptions: { position: nm.Position.RIGHT_CENTER },
      scaleControl: false,
      mapDataControl: false
    });
    return {
      provider: "naver",
      onIdle(cb) { nm.Event.addListener(map, "idle", cb); },
      bounds() {
        const b = map.getBounds();
        if (!b) return null;
        const sw = b.getSW(), ne = b.getNE();
        return { swLat: sw.lat(), swLng: sw.lng(), neLat: ne.lat(), neLng: ne.lng() };
      },
      center() { const c = map.getCenter(); return { lat: c.lat(), lng: c.lng() }; },
      zoom() { return map.getZoom(); },
      setView(lat, lng, z) { map.setCenter(new nm.LatLng(lat, lng)); if (z) map.setZoom(z); },
      resize() {
        try {
          if (typeof map.setSize === "function" && nm.Size) map.setSize(new nm.Size(el.clientWidth, el.clientHeight));
          else if (typeof map.refresh === "function") map.refresh();
        } catch (e) { /* 크기 갱신 실패는 무시 (다음 화면 변화 때 다시 맞춰짐) */ }
      },
      addMarker(o) {
        const icon = (html) => ({ content: html, anchor: new nm.Point(0, 0) });
        const m = new nm.Marker({ position: new nm.LatLng(o.lat, o.lng), map: map, icon: icon(o.html), zIndex: o.zIndex || 100 });
        if (o.onClick) nm.Event.addListener(m, "click", o.onClick);
        return { setHtml(h) { m.setIcon(icon(h)); }, remove() { m.setMap(null); } };
      }
    };
  }

  // ------------------------------------------------------------ 구글
  async function createGoogle(cfg, el, center, zoom, hooks) {
    const key = (cfg.googleMapsKey || "").trim();
    if (!key) throw fail("config", "Google Maps API 키가 비어 있습니다 (pnc-secret.yml 의 pnc.google.maps-key).");
    window.gm_authFailure = function () { if (hooks.onAuthFail) hooks.onAuthFail(); };
    await loadWithCallback("https://maps.googleapis.com/maps/api/js?key=" + encodeURIComponent(key)
      + "&v=weekly&language=ko&region=KR&loading=async&callback=__pncGoogleReady", "__pncGoogleReady");
    const g = window.google && window.google.maps;
    if (!g || typeof g.Map !== "function") throw fail("init", "Google 지도 스크립트는 받았지만 지도 기능을 찾지 못했습니다.");

    const map = new g.Map(el, {
      center: { lat: center.lat, lng: center.lng },
      zoom: zoom,
      disableDefaultUI: true,
      zoomControl: true,
      clickableIcons: false,
      gestureHandling: "greedy"
    });

    // 지도 ID 없이도 쓸 수 있는 HTML 마커 (요금 표시용)
    class HtmlMarker extends g.OverlayView {
      constructor(o) {
        super();
        this.o = o;
        this.div = document.createElement("div");
        this.div.style.position = "absolute";
        this.div.style.zIndex = String(o.zIndex || 100);
        this.div.innerHTML = o.html;
        if (o.onClick) this.div.addEventListener("click", (ev) => { ev.stopPropagation(); o.onClick(); });
        this.setMap(map);
      }
      onAdd() { this.getPanes().overlayMouseTarget.appendChild(this.div); }
      draw() {
        const p = this.getProjection().fromLatLngToDivPixel(new g.LatLng(this.o.lat, this.o.lng));
        if (p) { this.div.style.left = p.x + "px"; this.div.style.top = p.y + "px"; }
      }
      onRemove() { if (this.div.parentNode) this.div.parentNode.removeChild(this.div); }
    }

    return {
      provider: "google",
      onIdle(cb) { map.addListener("idle", cb); },
      bounds() {
        const b = map.getBounds();
        if (!b) return null;
        const sw = b.getSouthWest(), ne = b.getNorthEast();
        return { swLat: sw.lat(), swLng: sw.lng(), neLat: ne.lat(), neLng: ne.lng() };
      },
      center() { const c = map.getCenter(); return { lat: c.lat(), lng: c.lng() }; },
      zoom() { return map.getZoom(); },
      setView(lat, lng, z) { map.setCenter({ lat: lat, lng: lng }); if (z) map.setZoom(z); },
      resize() { try { g.event.trigger(map, "resize"); } catch (e) { /* ignore */ } },
      addMarker(o) {
        const m = new HtmlMarker(o);
        return { setHtml(h) { m.div.innerHTML = h; }, remove() { m.setMap(null); } };
      }
    };
  }

  async function create(provider, cfg, el, center, zoom, hooks) {
    const p = String(provider || "naver").toLowerCase();
    const adapter = p === "google" ? await createGoogle(cfg, el, center, zoom, hooks || {}) : await createNaver(cfg, el, center, zoom, hooks || {});
    ensureSize(el, adapter);
    return adapter;
  }

  /**
   * 안전장치: 지도 라이브러리가 컨테이너 스타일을 바꿔 높이가 0 이 되면 부모 크기로 다시 채움
   * (부모가 크기를 정해 주지 않는 레이아웃에서도 지도가 사라지지 않게)
   */
  function ensureSize(el, adapter) {
    if (el.clientHeight > 0 || !el.parentElement || el.parentElement.clientHeight === 0) return;
    el.style.position = "absolute";
    el.style.left = "0"; el.style.top = "0";
    el.style.width = "100%"; el.style.height = "100%";
    if (adapter && typeof adapter.resize === "function") adapter.resize();
    if (window.console) console.warn("[PNC] 지도 칸 높이가 0 이라 부모 크기로 다시 맞췄습니다.");
  }

  /** 지도 타일(이미지/캔버스)이 실제로 그려졌는지 ms 동안 지켜봄 */
  function watchTiles(el, ms) {
    return new Promise((resolve) => {
      const started = Date.now();
      (function check() {
        const imgs = Array.from(el.querySelectorAll("img"));
        const tile = imgs.some((i) => i.complete && i.naturalWidth >= 64 && i.naturalHeight >= 64);
        const canvas = Array.from(el.querySelectorAll("canvas")).some((c) => c.width >= 128 && c.height >= 128);
        if (tile || canvas) { resolve(true); return; }
        if (Date.now() - started >= ms) { resolve(false); return; }
        setTimeout(check, 500);
      })();
    });
  }

  window.PNCMap = { create: create, watchTiles: watchTiles };
})();
