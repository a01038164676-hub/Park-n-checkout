/* 공공데이터 연결 확인: 키 → API 응답 → DB 적재 → 마지막 동기화 → (선택) 실시간 잔여면 API */
(function () {
  "use strict";
  const { api, auth, esc, toast, fieldMsg } = window.PNC;
  const $ = (id) => document.getElementById(id);
  let pollTimer = null;

  function n(v) { return Number(v || 0).toLocaleString("ko-KR"); }

  function when(v) {
    if (!v) return "-";
    const d = new Date(v);
    if (isNaN(d)) return String(v);
    return d.toLocaleString("ko-KR", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" });
  }

  function row(state, title, text) {
    const mark = state === "ok" ? "✓" : state === "bad" ? "!" : state === "warn" ? "–" : "…";
    const cls = state === "ok" ? "ok" : state === "bad" ? "bad" : "";
    return '<li><span class="st ' + cls + '">' + mark + "</span><b>" + esc(title) + "</b><p>" + text + "</p></li>";
  }

  async function run() {
    $("checks").innerHTML = row("", "확인 중", "공공데이터포털에 1건만 요청해 보는 중입니다 (최대 1분).");
    $("advice").textContent = "확인 중…";
    let s;
    try {
      s = (await api("/parking/data-status?check=true")).data;
    } catch (e) {
      $("checks").innerHTML = row("bad", "PNC 서버", esc(e.message) + " — 서버가 켜져 있는지 확인하세요.");
      $("advice").textContent = "PNC 서버에 연결하지 못했습니다.";
      return;
    }
    render(s);
  }

  function render(s) {
    const rows = [];
    const std = s.apiCheck && s.apiCheck.standard;
    const kotsa = s.apiCheck && s.apiCheck.kotsa;
    const db = s.db || {};
    const last = s.lastSync;
    const done = s.lastCompletedSync;
    const advice = [];

    // 1. 키
    rows.push(s.keyConfigured
      ? row("ok", "서비스 키", "pnc-secret.yml 에 공공데이터 서비스 키가 들어 있습니다.")
      : row("bad", "서비스 키", '비어 있습니다. <span class="code">pnc-secret.yml</span> 의 <span class="code">pnc.public-data.service-key</span> 에 공공데이터포털 일반 인증키를 넣고 서버를 다시 실행하세요.'));
    if (!s.keyConfigured) advice.push("서비스 키를 넣고 서버를 다시 실행하세요.");

    // 2. 표준데이터 API
    if (std) {
      rows.push(std.ok
        ? row("ok", "전국주차장정보표준데이터 API", "정상 응답 (전체 " + n(std.totalCount) + "건, " + n(std.elapsedMs) + "ms)")
        : row("bad", "전국주차장정보표준데이터 API", esc(std.message)));
      if (!std.ok && s.keyConfigured) advice.push("API 호출이 실패했습니다: 위 오류 내용을 확인하세요. 인터넷·방화벽·키 승인 상태 문제일 수 있습니다.");
    }

    // 3. DB 적재
    const apiTotal = std && std.ok ? std.totalCount : (done ? done.totalCount : 0);
    const pub = db.publicData || 0;
    let dbText = "공공데이터 주차장 <b>" + n(pub) + "건</b> (전체 " + n(db.total) + "건)";
    if (apiTotal) dbText += " — API 전체 " + n(apiTotal) + "건 중 위치(위경도)가 없는 건은 지도에 못 올려 제외됩니다.";
    const dbOk = pub > 0 && (!apiTotal || pub >= apiTotal * 0.5);
    rows.push(row(pub === 0 ? "bad" : dbOk ? "ok" : "warn", "DB 에 들어간 주차장", dbText));

    // 4. 마지막 동기화
    if (last) {
      let t = "시작 " + when(last.startedAt) + (last.finishedAt ? ", 끝 " + when(last.finishedAt) : " (진행 중이거나 중단됨)")
        + " · 받은 " + n(last.fetched) + "건 / 새로 저장 " + n(last.inserted) + " / 갱신 " + n(last.updated) + " / 위치 없어 제외 " + n(last.skipped);
      if (last.failedPages) t += " · 실패한 페이지 " + last.failedPages + "개";
      if (last.error) t += '<br><span class="err-text">' + esc(last.error) + "</span>";
      rows.push(row(last.completed ? "ok" : "bad", last.completed ? "마지막 동기화: 끝까지 완료" : "마지막 동기화: 끝까지 받지 못함", t));
      if (!last.completed && !s.progress.running) advice.push("마지막 동기화가 중간에 끊겼습니다. 아래 [공공데이터 다시 받기]를 누르면 이어서 받습니다(이미 있는 건은 갱신).");
    } else {
      rows.push(row(s.progress && s.progress.running ? "" : "warn", "동기화 기록",
        "아직 기록이 없습니다. 서버 시작 시 자동으로 받거나 아래 [공공데이터 다시 받기]로 받을 수 있습니다."));
      if (pub === 0 && s.keyConfigured && !(s.progress && s.progress.running)) advice.push("아직 공공데이터를 받지 않았습니다. [공공데이터 다시 받기]를 누르세요.");
    }

    // 5. 실시간 잔여면 (선택)
    if (kotsa) {
      rows.push(kotsa.ok
        ? row("ok", "실시간 잔여면 API (선택)", "한국교통안전공단 API 정상 응답 — 연결된 주차장은 현장 잔여면이 표시됩니다.")
        : row("warn", "실시간 잔여면 API (선택)", esc(kotsa.message)
          + "<br>없어도 주차장 검색·예약은 정상 동작하며, 잔여면은 앱 예약 현황으로 표시됩니다."));
    }

    $("checks").innerHTML = rows.join("");
    if (!advice.length) {
      advice.push(pub > 0
        ? "공공데이터가 정상적으로 연결되어 있습니다. 메인 지도에서 원하는 지역으로 이동한 뒤 [이 위치에서 검색]을 누르면 주변 주차장이 나옵니다."
        : "확인이 끝났습니다.");
    }
    $("advice").textContent = advice.join(" ");
    showProgress(s.progress);
  }

  function showProgress(p) {
    clearTimeout(pollTimer);
    const card = $("progressCard");
    if (!p || !p.running) {
      card.hidden = true;
      $("syncBtn").disabled = false;
      return;
    }
    card.hidden = false;
    $("syncBtn").disabled = true;
    const pct = p.totalCount ? Math.min(100, Math.round(p.fetched * 100 / p.totalCount)) : 3;
    $("progressBar").style.width = pct + "%";
    $("progressText").textContent = p.page + "페이지 받는 중 · " + n(p.fetched) + " / " + (p.totalCount ? n(p.totalCount) : "?") + "건 (" + pct + "%)";
    pollTimer = setTimeout(poll, 3000);
  }

  async function poll() {
    try {
      const s = (await api("/parking/data-status")).data;
      if (s.progress && s.progress.running) { showProgress(s.progress); return; }
      showProgress(null);
      fieldMsg($("syncMsg"), "받기가 끝났습니다. 결과를 다시 확인합니다.", "ok");
      run();
    } catch (e) {
      pollTimer = setTimeout(poll, 5000);
    }
  }

  async function startSync() {
    if (!auth.isLoggedIn()) {
      fieldMsg($("syncMsg"), "다시 받기는 로그인한 뒤에 할 수 있습니다.", "err");
      return;
    }
    $("syncBtn").disabled = true;
    try {
      const r = (await api("/admin/sync/parking/start", { method: "POST" })).data;
      fieldMsg($("syncMsg"), r.message + " 1~5분 걸립니다. 이 화면을 닫아도 서버에서 계속 받습니다.", r.started ? "ok" : "");
      setTimeout(poll, 1500);
    } catch (e) {
      $("syncBtn").disabled = false;
      fieldMsg($("syncMsg"), e.message, "err");
      toast(e.message, true);
    }
  }

  $("backBtn").addEventListener("click", () => {
    if (history.length > 1) history.back(); else location.href = "/";
  });
  $("rerun").addEventListener("click", run);
  $("syncBtn").addEventListener("click", startSync);
  run();
})();
