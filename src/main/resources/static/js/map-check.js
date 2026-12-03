/* 지도 연결 진단: 설정 -> 현재 주소 -> 스크립트/인증/타일을 실제로 띄워 보고 원인을 알려줌 */
(function () {
  "use strict";
  const params = new URLSearchParams(location.search);
  const { api, esc } = window.PNC;

  // ------------------------------------------------------------ 측정용 프레임 (iframe 안에서 실행)
  if (params.get("frame") === "1") {
    runFrame();
    return;
  }

  async function runFrame() {
    const id = params.get("id");
    let reported = false;
    const report = (result, detail) => {
      if (reported) return;
      reported = true;
      window.parent.postMessage({ pncMapCheck: true, id: id, result: result, detail: detail || "" }, location.origin);
    };
    // 메인 화면과 같은 구조(바깥 칸이 크기를 정하고 지도 칸은 100%)로 띄워 봄
    document.body.innerHTML = '<div style="position:fixed;inset:0"><div id="probe" style="width:100%;height:100%;background:#dfe4e8"></div></div>';
    try {
      const cfg = Object.assign({}, (await api("/common/config")).data || {});
      if (params.get("param")) cfg.naverMapKeyParam = params.get("param");
      if (typeof window.PNCMap === "undefined") await window.PNC.loadScript("/js/mapkit.js");
      const el = document.getElementById("probe");
      await window.PNCMap.create(params.get("provider"), cfg, el, { lat: 37.4979, lng: 127.0276 }, 16,
        { onAuthFail: () => report("auth-fail") });
      const drawn = await window.PNCMap.watchTiles(el, 8000);
      if (el.clientHeight === 0) { report("zero-size"); return; }
      report(drawn ? "ok" : "no-tiles");
    } catch (e) {
      report(e.reason || "error", e.message);
    }
  }

  // ------------------------------------------------------------ 진단 화면
  const $ = (id) => document.getElementById(id);

  function item(st, title, text) {
    const mark = st === "ok" ? "✓" : st === "bad" ? "!" : "…";
    return '<li><span class="st ' + st + '">' + mark + "</span><b>" + esc(title) + "</b><p>" + text + "</p></li>";
  }

  function probe(id, provider, param) {
    return new Promise((resolve) => {
      const f = document.createElement("iframe");
      f.title = "지도 확인용";
      f.width = "400"; f.height = "300";
      f.src = "/map-check.html?frame=1&id=" + encodeURIComponent(id) + "&provider=" + provider + (param ? "&param=" + param : "");
      const timer = setTimeout(() => done({ result: "timeout", detail: "30초 안에 응답이 없습니다." }), 30000);
      // 확인용 화면 자체가 막힌 경우(보안 헤더 등) 바로 알려줌
      f.addEventListener("load", () => {
        try {
          if (!f.contentWindow || !f.contentWindow.location.href || f.contentWindow.location.href === "about:blank") throw new Error();
        } catch (e) {
          done({ result: "frame", detail: "" });
        }
      });
      function onMsg(ev) {
        if (ev.origin !== location.origin || !ev.data || !ev.data.pncMapCheck || ev.data.id !== id) return;
        done(ev.data);
      }
      let finished = false;
      function done(r) {
        if (finished) return;
        finished = true;
        clearTimeout(timer);
        window.removeEventListener("message", onMsg);
        f.remove();
        resolve(r);
      }
      window.addEventListener("message", onMsg);
      $("frames").appendChild(f);
    });
  }

  const RESULT_TEXT = {
    "ok": "지도 그림까지 정상으로 받았습니다.",
    "auth-fail": "지도 서버가 인증을 거부했습니다.",
    "no-tiles": "스크립트는 받았지만 지도 그림(타일)이 오지 않았습니다. 대부분 인증·도메인 설정 문제입니다.",
    "script": "지도 스크립트 파일을 내려받지 못했습니다 (인터넷 연결, 회사·학교 방화벽, 광고 차단 확장 프로그램).",
    "timeout": "지도 스크립트가 준비 신호를 보내지 않았습니다.",
    "zero-size": "지도는 받았지만 지도 칸의 높이가 0 이 되어 화면에 보이지 않습니다 (화면 배치 문제).",
    "frame": "진단용 화면을 열지 못했습니다. 서버를 최신 코드로 다시 시작했는지 확인하세요.",
    "config": "서버 설정에 키가 비어 있습니다.",
    "init": "스크립트는 받았지만 지도 기능을 찾지 못했습니다.",
    "error": "알 수 없는 오류가 발생했습니다."
  };

  function mask(v) { return v ? v.slice(0, 3) + "•••" + (v.length > 6 ? v.slice(-2) : "") : "(비어 있음)"; }

  async function run() {
    const list = $("checks");
    const rows = [];
    const paint = (extra) => { list.innerHTML = rows.join("") + (extra || ""); };
    $("advice").textContent = "확인 중…";

    let cfg;
    try {
      cfg = (await api("/common/config")).data || {};
    } catch (e) {
      rows.push(item("bad", "서버 설정 불러오기", esc(e.message)));
      paint();
      $("advice").textContent = "서버가 실행 중인지 먼저 확인하세요.";
      return;
    }
    const provider = String(cfg.mapProvider || "naver").toLowerCase();
    const param = cfg.naverMapKeyParam === "ncpClientId" ? "ncpClientId" : "ncpKeyId";
    const other = param === "ncpKeyId" ? "ncpClientId" : "ncpKeyId";
    rows.push(item("ok", "서버 설정",
      "지도: <span class=\"code\">" + esc(provider) + "</span>"
      + (provider === "google"
        ? ", Google 키 <span class=\"code\">" + esc(mask(cfg.googleMapsKey)) + "</span>"
        : ", 네이버 Client ID <span class=\"code\">" + esc(mask(cfg.naverMapClientId)) + "</span>, 인증 방식 <span class=\"code\">" + param + "</span>")));
    rows.push(item("ok", "지금 접속한 주소",
      "<span class=\"code\">" + esc(location.origin) + "</span> — " + (provider === "google"
        ? "Google Cloud 콘솔의 API 키 > HTTP 리퍼러에 <span class=\"code\">" + esc(location.origin) + "/*</span> 를 넣으세요."
        : "NCP 콘솔 > Maps > Application > Web 서비스 URL 에는 포트를 빼고 <span class=\"code\">" + esc(location.protocol + "//" + location.hostname)
          + "</span> 로 등록해야 합니다 (네이버 클라우드 공식 문제 해결 가이드: 포트·경로가 들어가면 인증 오류). localhost 와 127.0.0.1 은 따로 등록하세요.")));
    paint(item("", "지도 띄워 보기", "실제로 지도를 띄워 확인하는 중… (최대 30초)"));

    const main = await probe("main", provider, provider === "naver" ? param : null);
    rows.push(item(main.result === "ok" ? "ok" : "bad",
      provider === "google" ? "Google 지도" : "네이버 지도 (" + param + ")",
      esc(RESULT_TEXT[main.result] || main.result) + (main.detail ? " " + esc(main.detail) : "")));
    paint();

    let alt = null;
    if (provider === "naver" && (main.result === "auth-fail" || main.result === "no-tiles")) {
      paint(item("", "다른 인증 방식으로 다시 시도", other + " 로 확인하는 중…"));
      alt = await probe("alt", "naver", other);
      rows.push(item(alt.result === "ok" ? "ok" : "bad", "네이버 지도 (" + other + ")",
        esc(RESULT_TEXT[alt.result] || alt.result)));
      paint();
    }

    let advice;
    if (main.result === "ok") {
      advice = "지도 연결은 정상입니다. 메인 화면에서도 비어 보이면 Ctrl+F5 로 강력 새로고침하세요.";
    } else if (alt && alt.result === "ok") {
      advice = "지금 Client ID 는 예전 방식(" + other + ") 키입니다. src/main/resources/application.yml 의 "
        + "pnc.naver.map-key-param 을 " + other + " 로 바꾸고 서버를 다시 시작하세요.";
    } else if (main.result === "frame") {
      advice = RESULT_TEXT.frame + " IntelliJ 에서 서버를 멈췄다가 다시 실행한 뒤 이 화면을 새로고침(Ctrl+F5)하세요.";
    } else if (main.result === "script" || main.result === "timeout") {
      advice = RESULT_TEXT[main.result] + " 다른 네트워크(휴대폰 핫스팟 등)에서 열어 보거나 광고 차단을 끄고 다시 확인하세요.";
    } else if (main.result === "config") {
      advice = provider === "google"
        ? "pnc-secret.yml 의 pnc.google.maps-key 에 Google Maps API 키를 넣고 서버를 다시 시작하세요."
        : "pnc-secret.yml 의 pnc.naver.client-id 를 확인하고 서버를 다시 시작하세요.";
    } else if (provider === "google") {
      advice = "Google Cloud 콘솔에서 ① Maps JavaScript API 사용 설정 ② 결제 계정 연결 ③ API 키의 HTTP 리퍼러에 "
        + location.origin + "/* 추가를 확인하세요.";
    } else {
      advice = "네이버 클라우드 콘솔 설정 문제입니다. Maps > Application 에서 ① Dynamic Map 체크 ② Web 서비스 URL 을 포트 없이 "
        + location.protocol + "//" + location.hostname + " 로 등록 ③ 이 Client ID 가 그 Application 의 것인지(Client Secret 이 아님) 확인하세요. "
        + "저장 후 반영까지 몇 분 걸릴 수 있습니다. 계속 안 되면 application.yml 의 pnc.map.provider 를 google 로 바꿔 Google 지도로 쓸 수 있습니다.";
    }
    $("advice").textContent = advice;
  }

  $("backBtn").addEventListener("click", () => {
    if (history.length > 1) history.back(); else location.href = "/";
  });
  $("rerun").addEventListener("click", run);
  run();
})();
