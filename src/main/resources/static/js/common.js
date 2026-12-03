/* PNC 공통: API 호출, 토큰 관리, 메시지 창, 하단 탭, 포맷 */
(function () {
  "use strict";

  const KEY_ACCESS = "pnc.accessToken";
  const KEY_REFRESH = "pnc.refreshToken";
  const KEY_PROFILE = "pnc.profile";

  function store(key, value) {
    try {
      if (value === null || value === undefined) localStorage.removeItem(key);
      else localStorage.setItem(key, value);
    } catch (e) { /* 저장소 사용 불가 환경 */ }
  }

  function load(key) {
    try { return localStorage.getItem(key); } catch (e) { return null; }
  }

  function session(key, value) {
    try {
      if (value === undefined) return sessionStorage.getItem(key);
      if (value === null) sessionStorage.removeItem(key);
      else sessionStorage.setItem(key, value);
    } catch (e) { /* ignore */ }
    return null;
  }

  class ApiError extends Error {
    constructor(status, code, message, data) {
      super(message || "요청에 실패했습니다.");
      this.status = status;
      this.code = code;
      this.data = data;
    }
  }

  const auth = {
    get access() { return load(KEY_ACCESS); },
    get refresh() { return load(KEY_REFRESH); },
    get profile() {
      try { return JSON.parse(load(KEY_PROFILE) || "null"); } catch (e) { return null; }
    },
    save(tokenResponse) {
      store(KEY_ACCESS, tokenResponse.accessToken);
      if (tokenResponse.refreshToken) store(KEY_REFRESH, tokenResponse.refreshToken);
      store(KEY_PROFILE, JSON.stringify({
        memberType: tokenResponse.memberType, id: tokenResponse.id, name: tokenResponse.name
      }));
    },
    clear() {
      store(KEY_ACCESS, null);
      store(KEY_REFRESH, null);
      store(KEY_PROFILE, null);
    },
    isLoggedIn() { return !!load(KEY_ACCESS); },
    isUser() { const p = this.profile; return !!p && p.memberType === "USER"; }
  };

  let refreshing = null;

  async function refreshToken() {
    const rt = auth.refresh;
    if (!rt) return false;
    if (!refreshing) {
      refreshing = fetch("/auth/refresh", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ refreshToken: rt })
      }).then(async (res) => {
        if (!res.ok) { auth.clear(); return false; }
        const json = await res.json();
        auth.save(json.data);
        return true;
      }).catch(() => false).finally(() => { refreshing = null; });
    }
    return refreshing;
  }

  /**
   * API 호출. 성공 시 ApiResponse 전체({success, code, message, data})를 반환.
   * 실패 시 ApiError (status, code, message, data) 를 던집니다.
   */
  async function api(path, options) {
    const opts = options || {};
    const headers = { "Accept": "application/json" };
    if (opts.body !== undefined) headers["Content-Type"] = "application/json";
    if (auth.access) headers["Authorization"] = "Bearer " + auth.access;

    let res;
    try {
      res = await fetch(path, {
        method: opts.method || "GET",
        headers: headers,
        body: opts.body !== undefined ? JSON.stringify(opts.body) : undefined
      });
    } catch (e) {
      throw new ApiError(0, "NETWORK_ERROR", "서버에 연결할 수 없습니다. 서버가 실행 중인지 확인하세요.");
    }

    // 로그인/가입/찾기 요청의 401 은 "입력값 오류"이므로 토큰 재발급·로그아웃 처리를 하지 않는다
    const isAuthCall = path.indexOf("/auth/") === 0 && path !== "/auth/logout";

    if (res.status === 401 && !isAuthCall && !opts._retried && auth.refresh) {
      const ok = await refreshToken();
      if (ok) return api(path, Object.assign({}, opts, { _retried: true }));
    }

    let json = null;
    try { json = await res.json(); } catch (e) { json = null; }

    if (!res.ok || (json && json.success === false)) {
      if (res.status === 401 && !isAuthCall) auth.clear();
      throw new ApiError(res.status, json && json.code, json && json.message, json && json.data);
    }
    return json || { success: true, data: null };
  }

  let publicConfig = null;
  async function config() {
    if (!publicConfig) {
      const res = await api("/common/config");
      publicConfig = res.data || {};
    }
    return publicConfig;
  }

  // ------------------------------------------------------------ 화면 이동/로그인
  /** 로그인이 필요한 화면: 토큰이 없으면 초기 화면으로 */
  function requireLogin() {
    if (auth.isLoggedIn()) return true;
    location.replace("/login.html?next=" + encodeURIComponent(location.pathname + location.search));
    return false;
  }

  /** 다른 사이트로 튀지 않도록 같은 사이트 경로만 허용 */
  function safePath(p, fallback) {
    if (typeof p === "string" && p.startsWith("/") && !p.startsWith("//")) return p;
    return fallback;
  }

  /** 로그아웃 확인 문구: 비회원은 결제수단이 함께 삭제된다는 안내 추가 */
  function logoutQuestion() {
    const p = auth.profile;
    return p && p.memberType === "GUEST"
      ? "로그아웃할까요? 비회원으로 등록한 결제수단은 로그아웃하면 삭제됩니다."
      : "로그아웃할까요?";
  }

  async function logout(goTo) {
    try { if (auth.access) await api("/auth/logout", { method: "POST" }); } catch (e) { /* 만료된 토큰 등은 무시 */ }
    auth.clear();
    if (goTo) location.href = goTo;
  }

  // ------------------------------------------------------------ 메시지 창
  let msgDialog = null;
  function ensureMsgDialog() {
    if (msgDialog) return msgDialog;
    msgDialog = document.createElement("dialog");
    msgDialog.className = "msg";
    msgDialog.setAttribute("aria-labelledby", "pnc-msg-text");
    msgDialog.innerHTML = '<div class="msg-box"><p class="msg-text" id="pnc-msg-text"></p>'
      + '<div class="msg-actions"><button type="button" class="btn btn-ghost" data-act="cancel" hidden>취소</button>'
      + '<button type="button" class="btn btn-sign" data-act="ok">확인</button></div></div>';
    document.body.appendChild(msgDialog);
    return msgDialog;
  }

  /** 기획안의 "메세지 창": 확인 버튼을 누르면 resolve */
  function message(text) {
    return ask(text, { cancel: false }).then(() => undefined);
  }

  /** 확인/취소 메시지 창: 확인이면 true */
  function confirmBox(text, okLabel, cancelLabel) {
    return ask(text, { cancel: true, okLabel: okLabel, cancelLabel: cancelLabel });
  }

  function ask(text, opt) {
    const dlg = ensureMsgDialog();
    dlg.querySelector(".msg-text").textContent = text;
    const ok = dlg.querySelector('[data-act="ok"]');
    const cancel = dlg.querySelector('[data-act="cancel"]');
    ok.textContent = opt.okLabel || "확인";
    cancel.textContent = opt.cancelLabel || "취소";
    cancel.hidden = !opt.cancel;
    return new Promise((resolve) => {
      let result = false;
      const finish = () => {
        dlg.removeEventListener("close", finish);
        ok.onclick = null; cancel.onclick = null;
        resolve(result);
      };
      ok.onclick = () => { result = true; dlg.close(); };
      cancel.onclick = () => { result = false; dlg.close(); };
      dlg.addEventListener("close", finish);   // Esc 로 닫으면 취소
      if (dlg.open) dlg.close();
      dlg.showModal();
      ok.focus();
    });
  }

  let toastTimer = null;
  function toast(text, isError) {
    let el = document.getElementById("pnc-toast");
    if (!el) {
      el = document.createElement("div");
      el.id = "pnc-toast";
      el.className = "toast";
      el.setAttribute("role", "status");
      document.body.appendChild(el);
    }
    el.textContent = text;
    el.classList.toggle("error", !!isError);
    el.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { el.hidden = true; }, 3200);
  }

  /** 입력창 아래 안내 문구 (ok: 초록, err: 빨강, null: 지움) */
  function fieldMsg(el, text, kind) {
    if (!el) return;
    el.textContent = text || "";
    el.classList.toggle("ok", kind === "ok");
    el.classList.toggle("err", kind === "err");
  }

  // ------------------------------------------------------------ 아이콘 / 하단 탭
  const ICONS = {
    back: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M15 5l-7 7 7 7"/></svg>',
    close: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18"/></svg>',
    home: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linejoin="round" aria-hidden="true"><path d="M3 11l9-7 9 7v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"/></svg>',
    list: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><rect x="4" y="3" width="16" height="18" rx="2"/><path d="M8 8h8M8 12h8M8 16h5"/></svg>',
    gear: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/></svg>',
    search: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" aria-hidden="true"><circle cx="11" cy="11" r="7"/><path d="M20 20l-4-4"/></svg>',
    clock: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
    route: '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M21.7 11.3l-9-9a1 1 0 0 0-1.4 0l-9 9a1 1 0 0 0 0 1.4l9 9a1 1 0 0 0 1.4 0l9-9a1 1 0 0 0 0-1.4zM14 14.5V12h-4v3H8v-4a1 1 0 0 1 1-1h5V7.5l3.5 3.5z"/></svg>',
    ticket: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 8a2 2 0 0 0 2-2h14a2 2 0 0 0 2 2v2a2 2 0 0 0 0 4v2a2 2 0 0 0-2 2H5a2 2 0 0 0-2-2v-2a2 2 0 0 0 0-4z"/><path d="M14 6v12" stroke-dasharray="2 2.5"/></svg>',
    star: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linejoin="round" aria-hidden="true"><path d="M12 2.8l2.85 5.78 6.38.93-4.62 4.5 1.09 6.35L12 17.36l-5.7 3 1.09-6.35-4.62-4.5 6.38-.93z"/></svg>',
    calendar: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><rect x="3" y="5" width="18" height="16" rx="2"/><path d="M3 10h18M8 3v4M16 3v4"/></svg>'
  };

  function icon(name) { return ICONS[name] || ""; }

  const BRAND = '<a class="brand" href="/main.html" aria-label="Park N Checkout 홈"><span class="brand-p" aria-hidden="true">P</span><span>Park N Checkout</span></a>';

  /**
   * <nav class="tabbar" data-active="home|my|settings"> 를 채움
   * 휴대폰: 아래쪽 탭 (홈 / 나의 예약 / 설정)
   * PC: 맨 위 메뉴 막대 (로고 + 홈 / 나의 예약 / 설정 + 로그아웃) - 배치는 CSS 가 바꿈
   */
  function renderTabbar() {
    document.querySelectorAll("nav.tabbar[data-active]").forEach((nav) => {
      const active = nav.dataset.active;
      const items = [["home", "/main.html", "홈", "home"], ["my", "/my.html", "나의 예약", "list"], ["settings", "/settings.html", "설정", "gear"]];
      nav.setAttribute("aria-label", "주요 메뉴");
      // data-search="true" 인 화면(메인): PC 에서 로고와 메뉴 사이 가운데에 검색창 자리를 둠 (main.js 가 검색창을 옮겨 넣음)
      const searchSlot = nav.dataset.search === "true" ? '<div class="top-search-slot"></div>' : "";
      nav.classList.toggle("has-search", !!searchSlot);
      nav.innerHTML = BRAND + searchSlot + '<div class="nav-right"><div class="tabs">' + items.map(([key, href, label, ic]) =>
        '<a href="' + href + '"' + (key === active ? ' aria-current="page"' : "") + ">" + icon(ic) + "<span>" + label + "</span></a>").join("")
        + '</div><button type="button" class="nav-logout">로그아웃</button></div>';
      const out = nav.querySelector(".nav-logout");
      out.addEventListener("click", async () => {
        if (await confirmBox(logoutQuestion(), "로그아웃", "취소")) logout("/");
      });
    });
    // 메뉴 막대가 없는 화면(로그인·회원가입·찾기 등): PC 에서만 보이는 로고 막대
    const shell = document.querySelector(".shell");
    if (shell && !shell.querySelector("nav.tabbar") && !shell.classList.contains("landing-shell") && !shell.querySelector(".sitebar")) {
      const bar = document.createElement("header");
      bar.className = "sitebar";
      bar.innerHTML = BRAND.replace('href="/main.html"', 'href="' + (auth.isLoggedIn() ? "/main.html" : "/") + '"');
      shell.insertBefore(bar, shell.firstChild);
    }
    document.querySelectorAll("[data-icon]").forEach((el) => {
      if (!el.innerHTML.trim()) el.innerHTML = icon(el.dataset.icon);
    });
  }

  // ------------------------------------------------------------ 포맷
  function won(n) {
    if (n === null || n === undefined) return "-";
    return Number(n).toLocaleString("ko-KR") + "원";
  }

  function shortWon(n) {
    if (!n) return "무료";
    if (n >= 10000 && n % 1000 === 0) return (n / 10000).toLocaleString("ko-KR", { maximumFractionDigits: 1 }) + "만";
    return Number(n).toLocaleString("ko-KR");
  }

  function esc(s) {
    return String(s === null || s === undefined ? "" : s)
      .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
  }

  function pad(n) { return String(n).padStart(2, "0"); }

  function isoDate(d) {
    return d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate());
  }

  const DAYS = ["일", "월", "화", "수", "목", "금", "토"];

  function dateLabel(iso) {
    const d = new Date(iso + "T00:00:00");
    if (isNaN(d.getTime())) return iso;
    return (d.getMonth() + 1) + "월 " + d.getDate() + "일 (" + DAYS[d.getDay()] + ")";
  }

  function dateTimeLabel(s) {
    if (!s) return "-";
    const d = new Date(s);
    if (isNaN(d.getTime())) return s;
    return (d.getMonth() + 1) + "/" + d.getDate() + " " + pad(d.getHours()) + ":" + pad(d.getMinutes());
  }

  // 차종: 기획안 회원가입 화면의 경차/소형/중형/대형/기타 (+ 친환경 할인용 전기·친환경차)
  const CAR_TYPES = [
    ["COMPACT", "경차"], ["SMALL", "소형"], ["MIDSIZE", "중형"], ["LARGE", "대형"], ["EV", "전기·친환경차"], ["ETC", "기타"]
  ];
  const LEGACY_CAR_TYPES = { GENERAL: "일반", SUV: "SUV", VAN: "승합" };

  function carTypeLabel(code) {
    const f = CAR_TYPES.find(([v]) => v === code);
    return f ? f[1] : (LEGACY_CAR_TYPES[code] || code || "-");
  }

  /** 차종 <option> 목록. placeholder 가 있으면 맨 위에 "선택하세요" */
  function carTypeOptions(selected, placeholder) {
    let html = placeholder ? '<option value="">' + esc(placeholder) + "</option>" : "";
    const list = CAR_TYPES.slice();
    if (selected && !list.some(([v]) => v === selected) && LEGACY_CAR_TYPES[selected]) {
      list.push([selected, LEGACY_CAR_TYPES[selected]]);   // 예전에 저장된 차종도 그대로 보이게
    }
    html += list.map(([v, l]) =>
      '<option value="' + v + '"' + (v === selected ? " selected" : "") + ">" + l + "</option>").join("");
    return html;
  }

  /**
   * 초과 요금 안내 문구 - 주차장마다 다름 (공공데이터의 추가단위시간/추가단위요금)
   * @param lot 주차장 상세(/parking/{id}) - overtimeUnitMinutes, overtimeUnitFee, overtimeRuleSource
   * @param c   공개 설정(/common/config) - graceMinutes
   */
  function overtimeRuleText(lot, c) {
    const grace = c && c.graceMinutes != null ? c.graceMinutes : 10;
    if (!lot) return "예약 종료 후 " + grace + "분까지는 무료, 그 뒤로는 주차장마다 정해진 추가 요금이 붙습니다.";
    if (lot.overtimeRuleSource === "FREE" || !(lot.overtimeUnitFee > 0)) return "무료 주차장이라 초과 요금이 없습니다.";
    return "예약 종료 후 " + grace + "분까지는 무료, 그 뒤로는 " + lot.overtimeUnitMinutes + "분마다 " + won(lot.overtimeUnitFee)
      + "씩 붙습니다" + (lot.overtimeRuleSource === "PUBLIC_DATA" ? " (이 주차장의 요금 정보 기준)." : " (요금 정보가 없어 1시간 요금으로 환산).");
  }

  function statusLabel(s) {
    return ({
      PENDING_PAYMENT: "결제 대기", CONFIRMED: "예약 확정", PAYMENT_FAILED: "결제 실패",
      CHECKED_OUT: "출차 완료", CANCELLED: "취소됨"
    })[s] || s;
  }

  function loadScript(src) {
    return new Promise((resolve, reject) => {
      const s = document.createElement("script");
      s.src = src;
      s.async = true;
      s.onload = () => resolve();
      s.onerror = () => reject(new Error("스크립트를 불러오지 못했습니다: " + src));
      document.head.appendChild(s);
    });
  }

  /**
   * 토스페이먼츠 결제창으로 카드(빌링키) 등록.
   * 등록이 끝나면 billing-success.html 이 카드를 저장하고 returnTo 로 돌려보냅니다.
   */
  async function registerCard(returnTo) {
    const prep = (await api("/payment/card/prepare")).data;
    if (!prep.clientKey) throw new Error("토스페이먼츠 클라이언트 키가 설정되지 않았습니다.");
    if (typeof window.TossPayments !== "function") {
      await loadScript("https://js.tosspayments.com/v2/standard");
    }
    session("pnc.returnTo", safePath(returnTo, location.pathname + location.search));
    const tossPayments = window.TossPayments(prep.clientKey);
    const payment = tossPayments.payment({ customerKey: prep.customerKey });
    const req = {
      method: "CARD",
      successUrl: location.origin + "/billing-success.html",
      failUrl: location.origin + "/billing-fail.html",
      customerName: prep.customerName || "PNC 고객"
    };
    if (prep.customerEmail) req.customerEmail = prep.customerEmail;

    // <dialog>.showModal() 로 연 창은 브라우저 최상위 레이어(top layer)에 그려져 z-index 와 상관없이
    // 항상 맨 위에 보인다. 그대로 두면 토스 결제창(iframe)이 그 뒤로 숨으므로, 결제창을 띄우기 전에 닫고
    // 사용자가 결제창을 닫거나 실패하면 다시 연다. (성공 시에는 billing-success 페이지로 이동)
    const openDialogs = Array.from(document.querySelectorAll("dialog[open]"));
    openDialogs.forEach((d) => d.close());
    try {
      await payment.requestBillingAuth(req);
    } catch (e) {
      openDialogs.forEach((d) => { try { if (!d.open) d.showModal(); } catch (ignore) { /* ignore */ } });
      throw e;
    }
  }

  window.PNC = {
    api, auth, config, ApiError, requireLogin, safePath, logout, logoutQuestion, session,
    message, confirmBox, toast, fieldMsg, icon, renderTabbar,
    won, shortWon, esc, pad, isoDate, dateLabel, dateTimeLabel, DAYS,
    CAR_TYPES, carTypeLabel, carTypeOptions, statusLabel, overtimeRuleText, loadScript, registerCard
  };

  document.addEventListener("DOMContentLoaded", renderTabbar);
})();
