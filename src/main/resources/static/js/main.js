/* 메인: 지도 + 검색 + 주차장 상세(하단 화면) + 날짜별 요금 */
(function () {
  "use strict";
  const { api, auth, config, won, esc, icon, isoDate, dateLabel, toast, fieldMsg, requireLogin } = window.PNC;
  if (!requireLogin()) return;

  const $ = (id) => document.getElementById(id);
  const PC = window.matchMedia("(min-width: 900px)");
  const isPc = () => PC.matches;
  const state = {
    map: null,              // PNCMap 어댑터 (네이버/구글)
    markers: new Map(),     // lotId -> { marker, lot }
    centerMarker: null,
    quietUntil: 0,          // 검색 결과로 지도를 옮긴 직후에는 "이 지역 검색" 버튼을 띄우지 않음
    areaLoading: false,
    aiMode: false,
    detail: null,
    selectedDate: isoDate(new Date()),
    selectedFee: null,
    selectedLotId: null,
    defaultCenter: { lat: 37.4979, lng: 127.0276 },
    hasResults: false,
    autoUpdate: false,      // "지도 이동 시 결과 업데이트" 체크 (이 위치 결과에만 적용, AI·키워드 검색 결과는 바꾸지 않음)
    resultsKind: null,      // 지금 목록: "ai"(AI 검색) / "keyword"(키워드 검색) / "area"(이 위치에서 검색) / null
    searchSeq: 0,           // 검색할 때마다 증가: 늦게 도착한 지역 불러오기 응답이 검색 결과를 덮어쓰지 않게
    sort: readSort(),       // 3단계 정렬: AI / DISTANCE / PRICE_ASC / PRICE_DESC (마지막으로 고른 것을 기억)
    results: null,          // 지금 보여 주는 결과 {kind, title, sub, lots(서버 순서), aiOrder, aiBasis, note}
    showAiNote: false,      // AI 분석 안내 박스 표시 여부 (서버 설정 pnc.ui.show-ai-note, 기본 숨김)
    favs: [],               // 즐겨찾기 (저장한 순서대로) [{favoriteId, order, savedAt, lot}]
    favIds: new Set()       // 즐겨찾기한 lotId - 검색 결과·상세의 별 표시용
  };

  // ------------------------------------------------------------ 초기화
  async function init() {
    placeSearch();
    PC.addEventListener("change", placeSearch);
    watchPanel();
    bindUi();
    bindHistory();
    bindFavorites();
    bindSort();
    loadFavorites();
    let cfg = {};
    try {
      cfg = await config();
      if (cfg.defaultCenter) state.defaultCenter = cfg.defaultCenter;
      state.showAiNote = cfg.showAiNote === true;   // 배포 버전은 false: AI 분석 안내 박스를 숨김
    } catch (e) {
      toast(e.message, true);
    }
    await initMap(cfg);

    const lotParam = new URLSearchParams(location.search).get("lot");
    if (lotParam) openLot(Number(lotParam));
  }

  function providerName(p) { return p === "google" ? "Google 지도" : "네이버 지도"; }

  function authFailText(provider) {
    if (provider === "google") {
      return "Google Maps API 키 인증에 실패했습니다. Cloud 콘솔에서 Maps JavaScript API 사용 설정, 결제 계정 연결, "
        + "키의 HTTP 리퍼러 제한에 " + location.origin + "/* 가 있는지 확인하세요.";
    }
    return "네이버 지도 인증에 실패했습니다. NCP 콘솔 > Maps > Application 에서 ① Dynamic Map 이 선택되어 있는지 "
      + "② Web 서비스 URL 에 " + location.protocol + "//" + location.hostname + " 이 포트 없이 등록되어 있는지 확인하세요 "
      + "(" + location.origin + " 처럼 포트를 붙이면 인증 오류가 납니다). 설정 저장 후 반영까지 몇 분 걸릴 수 있습니다.";
  }

  async function initMap(cfg) {
    const provider = String(cfg.mapProvider || "naver").toLowerCase();
    try {
      state.map = await window.PNCMap.create(provider, cfg, $("map"),
        state.defaultCenter, 16, { onAuthFail: () => showFallback(providerName(provider) + " 인증 실패", authFailText(provider)) });
    } catch (e) {
      showFallback(providerName(provider) + "를 불러오지 못했습니다", (e.message || "") + " 검색창으로는 계속 주차장을 찾을 수 있습니다.");
      return;
    }
    // 지도를 움직여도 바로 다시 불러오지 않고 "이 지역 검색" 버튼을 띄움 (처음 한 번만 자동으로 불러옴)
    state.quietUntil = Date.now() + 1500;
    let timer = null;
    state.map.onIdle(() => { clearTimeout(timer); timer = setTimeout(onMapMoved, 200); });
    // 새로고침·절전 후 다시 열었을 때: 저장해 둔 검색 결과가 있으면 그대로 다시 보여 줌 (없으면 처음 한 번 지역 주차장)
    if (!restoreSearch()) loadArea();

    // 스크립트는 받았는데 지도 그림이 안 나오는 경우(빈 화면)를 직접 확인해서 알려줌
    const drawn = await window.PNCMap.watchTiles($("map"), 10000);
    if (!drawn && $("mapFallback").hidden) {
      showFallback("지도 그림을 받지 못했습니다", authFailText(provider), true);
    }
  }

  function showFallback(title, text, overlay) {
    $("mapFallbackTitle").textContent = title;
    $("mapFallbackText").textContent = text;
    $("mapFallback").classList.toggle("overlay", !!overlay);
    $("mapFallback").hidden = false;
  }

  // ------------------------------------------------------------ 이 지역 검색
  /**
   * 지도를 움직였을 때 (절전에서 깨어나 지도가 크기를 다시 잴 때도 여기로 옴)
   * - AI·키워드 검색 결과가 떠 있으면 결과는 그대로 두고 [이 위치에서 검색] 버튼만 띄움
   * - 이 위치 결과(또는 결과 없음) + "지도 이동 시 결과 업데이트" 체크면 바로 다시 불러옴
   */
  function onMapMoved() {
    if (Date.now() < state.quietUntil) return;   // 프로그램이 지도를 옮긴 경우
    const searchShown = state.resultsKind === "ai" || state.resultsKind === "keyword";
    if (searchShown) { rememberView(); showAreaButton(); return; }
    if (state.autoUpdate) { loadArea("auto"); return; }
    showAreaButton();
  }

  function showAreaButton() {
    const btn = $("areaSearch");
    const note = $("aiNote");
    // 휴대폰 화면: AI 분석 안내가 떠 있으면 그 아래에 둠 (PC 는 안내가 왼쪽 패널에 있어 지도 위쪽 가운데 고정)
    const mobile = window.matchMedia("(max-width: 899px)").matches;
    btn.style.top = !mobile || note.hidden ? "" : (note.offsetTop + note.offsetHeight + 8) + "px";
    btn.hidden = false;
  }

  /**
   * 지금 보이는 지도 영역의 주차장을 불러와 표시
   * fromButton: true("이 지역 검색" 버튼) / "auto"(지도 이동 시 결과 업데이트) / 없음(처음 한 번)
   * PC 는 버튼·자동 업데이트일 때 왼쪽 목록에도 가까운 순으로 보여 줌
   */
  async function loadArea(fromButton) {
    if (!state.map || state.areaLoading) return;
    const b = state.map.bounds();
    if (!b) return;
    const btn = $("areaSearch");
    // 버튼을 누르면 AI·키워드 검색 결과를 해제하고 지금 지도 위치에서 새로 찾음
    if (fromButton === true) { state.searchSeq++; clearSavedSearch(); }
    const seq = state.searchSeq;
    state.areaLoading = true;
    btn.disabled = true;
    const qs = new URLSearchParams({
      swLat: b.swLat, swLng: b.swLng, neLat: b.neLat, neLng: b.neLng, date: isoDate(new Date())
    });
    try {
      const lots = (await api("/parking/map?" + qs.toString())).data || [];
      // 불러오는 사이에 검색을 했으면 이 응답은 버림 (검색 결과 마커를 덮어쓰지 않게)
      if (seq !== state.searchSeq) return;
      if (!fromButton && (state.resultsKind === "ai" || state.resultsKind === "keyword")) return;
      btn.hidden = true;
      // 자동 업데이트는 목록이 열려 있을 때만 목록을 바꿈 (닫아 둔 목록이 지도를 움직일 때마다 다시 뜨지 않게)
      if (isPc() && (fromButton === true || (fromButton === "auto" && state.hasResults))) {
        const c = state.map.center();
        lots.forEach((l) => { l.distanceM = Math.round(distance(c.lat, c.lng, l.lat, l.lng)); });
        lots.sort((a, b) => a.distanceM - b.distanceM);
        if (state.centerMarker) { state.centerMarker.remove(); state.centerMarker = null; }
        $("aiNote").hidden = true;
        showResults("area", "이 위치 주차장", lots.length ? lots.length + "곳 · 지도 가운데 기준" : "", lots, null);
      } else {
        if (fromButton) { leaveSearchResults(); state.resultsKind = "area"; }
        renderMarkers(lots);
      }
      if (fromButton === true && !lots.length) toast("이 지역에는 주차장 정보가 없습니다. 지도를 옮기거나 축소해 보세요.");
    } catch (e) {
      toast(e.message, true);
    } finally {
      state.areaLoading = false;
      btn.disabled = false;
    }
  }

  function distance(lat1, lng1, lat2, lng2) {
    const r = Math.PI / 180;
    const a = Math.sin((lat2 - lat1) * r / 2) ** 2
      + Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin((lng2 - lng1) * r / 2) ** 2;
    return 12742000 * Math.asin(Math.sqrt(a));
  }

  // ------------------------------------------------------------ 화면 배치 (PC / 휴대폰)
  /** 검색창: PC 는 맨 위 메뉴 막대 가운데, 휴대폰은 지도 위쪽 */
  function placeSearch() {
    const wrap = $("searchWrap");
    const slot = document.querySelector(".tabbar .top-search-slot");
    if (isPc() && slot) {
      if (wrap.parentElement !== slot) slot.appendChild(wrap);
    } else if (wrap.parentElement !== $("mapArea")) {
      $("mapArea").insertBefore(wrap, $("sidePanel"));
    }
  }

  /** 왼쪽 패널에 보일 내용(검색 결과/상세/AI 안내)이 있을 때만 패널을 펼침 */
  function syncPanel() {
    const open = !$("results").hidden || !$("sheet").hidden || !$("aiNote").hidden;
    $("sidePanel").classList.toggle("open", open);
    $("mapArea").classList.toggle("panel-open", open);
  }

  function watchPanel() {
    new MutationObserver(syncPanel).observe($("sidePanel"), { attributes: true, subtree: true, attributeFilter: ["hidden"] });
    syncPanel();
  }

  // ------------------------------------------------------------ 지도 마커
  /** 마커: [1시간] 3,000원 / [하루종일] 15,000원 / [무료] / 요금 정보 없으면 P */
  function markerHtml(lot) {
    const sel = lot.lotId === state.selectedLotId ? " selected" : "";
    const title = ' title="' + esc(lot.name) + '"';
    if (lot.free) {
      return '<div class="lot-pin free' + sel + '"' + title + '><span class="unit">무료</span><b>0원</b></div>';
    }
    if (lot.hourlyFee > 0) {
      return '<div class="lot-pin' + sel + '"' + title + '><span class="unit">1시간</span><b>' + esc(won(lot.hourlyFee)) + "</b></div>";
    }
    if (lot.dailyFee > 0) {
      return '<div class="lot-pin' + sel + '"' + title + '><span class="unit">하루종일</span><b>' + esc(won(lot.dailyFee)) + "</b></div>";
    }
    return '<div class="lot-dot' + sel + '"' + title + ">P</div>";
  }

  function renderMarkers(lots) {
    if (!state.map) return;
    const keep = new Set(lots.map((l) => l.lotId));
    for (const [id, m] of state.markers) {
      if (!keep.has(id)) { m.marker.remove(); state.markers.delete(id); }
    }
    for (const lot of lots) {
      const existing = state.markers.get(lot.lotId);
      if (existing) {
        existing.lot = lot;
        existing.marker.setHtml(markerHtml(lot));
        continue;
      }
      const marker = state.map.addMarker({
        lat: lot.lat, lng: lot.lng, html: markerHtml(lot), zIndex: lot.hourlyFee > 0 || lot.free ? 100 : 50,
        onClick: () => openLot(lot.lotId)
      });
      state.markers.set(lot.lotId, { marker: marker, lot: lot });
    }
  }

  function refreshMarkerStyles() {
    for (const [, m] of state.markers) m.marker.setHtml(markerHtml(m.lot));
  }

  function moveTo(center) {
    if (!state.map || !center) return;
    state.quietUntil = Date.now() + 1500;   // 검색 결과로 옮긴 것이므로 "이 지역 검색" 버튼을 띄우지 않음
    $("areaSearch").hidden = true;
    state.map.setView(center.lat, center.lng, 15);
    if (state.centerMarker) state.centerMarker.remove();
    state.centerMarker = state.map.addMarker({
      lat: center.lat, lng: center.lng, zIndex: 10,
      html: '<div class="center-pin" title="' + esc(center.label || "") + '"></div>'
    });
  }

  // ------------------------------------------------------------ 검색
  function bindUi() {
    $("modeToggle").addEventListener("click", () => {
      setMode(!state.aiMode);
      $("searchInput").focus();
    });
    $("searchForm").addEventListener("submit", (ev) => {
      ev.preventDefault();
      runSearch($("searchInput").value.trim());
    });
    try { state.autoUpdate = localStorage.getItem("pnc.autoUpdate") === "1"; } catch (e) { state.autoUpdate = false; }
    $("autoUpdate").checked = state.autoUpdate;
    $("autoUpdate").addEventListener("change", () => {
      state.autoUpdate = $("autoUpdate").checked;
      try { localStorage.setItem("pnc.autoUpdate", state.autoUpdate ? "1" : "0"); } catch (e) { /* 저장 안 돼도 이번 화면에서는 동작 */ }
      if (state.autoUpdate && !$("areaSearch").hidden) loadArea("auto");
    });
    $("closeResults").addEventListener("click", closeResults);
    $("resultsList").addEventListener("click", (ev) => {
      const star = ev.target.closest("button[data-fav]");
      if (star) { toggleFavorite(Number(star.dataset.fav)); return; }
      const btn = ev.target.closest("[data-lot]");
      if (btn) openLot(Number(btn.dataset.lot));
    });
    $("areaSearch").addEventListener("click", () => loadArea(true));
    $("closeSheet").addEventListener("click", closeSheet);
    $("mapFallbackClose").addEventListener("click", () => { $("mapFallback").hidden = true; });
    $("calBtn").addEventListener("click", toggleDatePick);
    $("pickApply").addEventListener("click", applyDate);
    [$("pickMonth"), $("pickDay")].forEach((el) => el.addEventListener("keydown", (ev) => {
      if (ev.key === "Enter") { ev.preventDefault(); applyDate(); }
    }));
    $("reserveBtn").addEventListener("click", () => {
      if (!state.detail) return;
      location.href = "/reserve.html?lot=" + state.detail.lotId + "&date=" + state.selectedDate;
    });
  }

  function setMode(ai) {
    state.aiMode = !!ai;
    $("modeToggle").setAttribute("aria-pressed", String(state.aiMode));
    $("searchInput").placeholder = state.aiMode
      ? "예) 강남역 근처 대형차 가능한 저렴한 곳"
      : "지역·건물·장소 또는 주차장 이름";
  }

  function runSearch(q) {
    if (!q) { toast("검색어를 입력하세요."); return; }
    state.searchSeq++;
    addHistory(q, state.aiMode);
    closeHistory();
    if (state.aiMode) aiSearch(q); else keywordSearch(q);
  }

  // ------------------------------------------------------------ 최근 검색어 (이 브라우저에만 저장)
  const HISTORY_MAX = 10;
  const history = { items: [], index: -1 };

  function historyKey() {
    const p = auth.profile;
    return "pnc.searchHistory." + (p && p.id ? (p.memberType || "U") + "." + p.id : "anon");
  }

  function readHistory() {
    try {
      const v = JSON.parse(localStorage.getItem(historyKey()) || "[]");
      return Array.isArray(v) ? v.filter((h) => h && typeof h.q === "string" && h.q) : [];
    } catch (e) {
      return [];
    }
  }

  function writeHistory(list) {
    try { localStorage.setItem(historyKey(), JSON.stringify(list.slice(0, HISTORY_MAX))); } catch (e) { /* 저장 불가 환경 */ }
  }

  function addHistory(q, ai) {
    const list = readHistory().filter((h) => !(h.q === q && !!h.ai === !!ai));
    list.unshift({ q: q, ai: !!ai, at: Date.now() });
    writeHistory(list);
  }

  function renderHistory() {
    const typed = $("searchInput").value.trim().toLowerCase();
    history.items = readHistory().filter((h) => !typed || h.q.toLowerCase().includes(typed));
    history.index = -1;
    if (!history.items.length) { closeHistory(); return; }
    closeFavPanel();
    $("historyList").innerHTML = history.items.map((h, i) =>
      '<li role="option" id="hist-' + i + '" aria-selected="false" data-i="' + i + '">'
      + '<span class="h-icon">' + icon("clock") + "</span>"
      + '<span class="h-text">' + esc(h.q) + "</span>"
      + (h.ai ? '<span class="h-ai">AI</span>' : "")
      + '<button type="button" class="h-del" data-del="' + i + '" aria-label="' + esc(h.q) + ' 기록 삭제">' + icon("close") + "</button>"
      + "</li>").join("");
    $("searchHistory").hidden = false;
    $("searchInput").setAttribute("aria-expanded", "true");
  }

  function closeHistory() {
    $("searchHistory").hidden = true;
    $("searchInput").setAttribute("aria-expanded", "false");
    $("searchInput").removeAttribute("aria-activedescendant");
    history.index = -1;
  }

  function highlightHistory(i) {
    const n = history.items.length;
    if (!n) return;
    history.index = (i + n) % n;
    $("historyList").querySelectorAll("li").forEach((li, k) => li.setAttribute("aria-selected", String(k === history.index)));
    $("searchInput").setAttribute("aria-activedescendant", "hist-" + history.index);
  }

  function chooseHistory(i) {
    const h = history.items[i];
    if (!h) return;
    $("searchInput").value = h.q;
    setMode(h.ai);
    runSearch(h.q);
  }

  function bindHistory() {
    const input = $("searchInput");
    input.addEventListener("focus", renderHistory);
    input.addEventListener("click", () => { if ($("searchHistory").hidden) renderHistory(); });
    input.addEventListener("input", renderHistory);
    input.addEventListener("keydown", (ev) => {
      const open = !$("searchHistory").hidden;
      if (ev.key === "ArrowDown") { ev.preventDefault(); if (!open) renderHistory(); else highlightHistory(history.index + 1); }
      else if (ev.key === "ArrowUp" && open) { ev.preventDefault(); highlightHistory(history.index - 1); }
      else if (ev.key === "Escape" && open) { ev.preventDefault(); closeHistory(); }
      else if (ev.key === "Enter" && open && history.index >= 0) { ev.preventDefault(); chooseHistory(history.index); }
    });
    // 목록을 누르는 동안 입력창 포커스가 빠져 목록이 닫히지 않게
    $("searchHistory").addEventListener("mousedown", (ev) => ev.preventDefault());
    $("historyList").addEventListener("click", (ev) => {
      const del = ev.target.closest("[data-del]");
      if (del) {
        const h = history.items[Number(del.dataset.del)];
        writeHistory(readHistory().filter((x) => !(x.q === h.q && !!x.ai === !!h.ai)));
        renderHistory();
        input.focus();
        return;
      }
      const li = ev.target.closest("li[data-i]");
      if (li) chooseHistory(Number(li.dataset.i));
    });
    $("historyClear").addEventListener("click", () => { writeHistory([]); closeHistory(); input.focus(); });
    document.addEventListener("pointerdown", (ev) => {
      if (!$("searchWrap").contains(ev.target)) { closeHistory(); closeFavPanel(); }
    });
  }

  async function keywordSearch(q) {
    $("aiNote").hidden = true;
    try {
      // 지금 지도 가운데를 함께 보내면 같은 이름 장소(롯데월드 서울/부산, 시청 …)가 여러 곳일 때 가까운 곳을 고름
      const c = state.map ? state.map.center() : state.defaultCenter;
      const r = (await api("/parking/search?keyword=" + encodeURIComponent(q)
        + (c ? "&lat=" + c.lat + "&lng=" + c.lng : ""))).data;
      if (!r.lots.length) {
        toast(r.center
          ? "'" + q + "' 주변에서 주차장을 찾지 못했습니다. 다른 장소나 주소로 검색해 보세요."
          : "'" + q + "' 위치를 찾지 못했습니다. 역 이름, 건물 이름이나 주소로 다시 입력해 주세요.");
        return;
      }
      const sub = "'" + q + "' 주변 " + r.lots.length + "곳";
      showResults("keyword", "검색 결과", sub, r.lots, r.center);
      saveSearch({ kind: "keyword", title: "검색 결과", sub: sub, lots: r.lots, center: r.center, query: q, ai: false });
    } catch (e) {
      toast(e.message, true);
    }
  }

  async function aiSearch(q) {
    const body = { query: q, sort: state.sort };
    const c = state.map ? state.map.center() : state.defaultCenter;
    body.lat = c.lat; body.lng = c.lng;
    const note = $("aiNote");
    if (state.showAiNote) {
      note.hidden = false;
      note.textContent = "문장을 분석하는 중…";
    } else {
      note.hidden = true;
    }
    setSearching(true);
    try {
      const r = (await api("/parking/search/ai", { method: "POST", body: body })).data;
      const cr = r.criteria;
      const conds = [];
      if (cr.category === "PUBLIC") conds.push("공영");
      if (cr.category === "PRIVATE") conds.push("민영");
      if (cr.feeType === "FREE") conds.push("무료");
      if (cr.feeType === "PAID") conds.push("유료(무료 제외)");
      if (cr.maxHourlyFee) conds.push("1시간 " + won(cr.maxHourlyFee) + " 이하");
      if (cr.carType && cr.carType !== "GENERAL") conds.push("차종 " + PNC.carTypeLabel(cr.carType));
      if (cr.lotType) conds.push(cr.lotType);
      if (cr.open24h) conds.push("24시간 운영");
      if (cr.reservableOnly) conds.push("앱 예약 가능");
      if (cr.nameKeyword) conds.push("이름 '" + cr.nameKeyword + "'");
      const st = r.stages || {};
      const where = cr.locationKeyword || (r.center && r.center.label) || "지도 위치";
      const kw = (cr.keywords || []).join(" · ");
      const aiNote = {
        engine: String(r.engine || "").startsWith("GEMINI") ? "Gemini 분석" : "기본 분석",
        parts: (kw ? "키워드 " + kw + "\n" : "")
          + "① 조건 " + (conds.length ? conds.join(", ") : "추가 조건 없음") + (st.keywordMatched !== undefined ? " (" + num(st.keywordMatched) + "곳)" : "")
          + " → ② " + where + " 1km" + (st.withinRadius !== undefined ? " (" + num(st.withinRadius) + "곳)" : ""),
        sortable: true,   // ③ 은 지금 고른 정렬로 채움 (showAiNote)
        // 단계별 개수는 윗줄에 이미 있으므로, 결과가 있을 때는 그 밖의 안내(위치를 못 찾음 등)만 보여 줌
        message: r.lots.length ? String(r.message || "").replace(/\s*1단계 조건 일치.*$/, "") : (r.message || "")
      };
      showAiNote(aiNote);
      if (r.lots.length) {
        const sub = r.lots.length + "곳 · " + where + " 1km 안";
        const extra = { aiOrder: r.aiOrder || [], aiBasis: r.aiBasis || "", note: aiNote };
        showResults("ai", "AI 검색 결과", sub, r.lots, r.center, extra);
        saveSearch({ kind: "ai", title: "AI 검색 결과", sub: sub, lots: r.lots, center: r.center, query: q, ai: true, note: aiNote,
          aiOrder: extra.aiOrder, aiBasis: extra.aiBasis });
        // 안내 박스를 숨긴 경우: '위치를 못 찾아 지도 위치 기준' 같은 안내는 잠깐 알림으로
        if (!state.showAiNote && aiNote.message) toast(aiNote.message);
      } else {
        closeResults();
        if (state.showAiNote) showAiNote(aiNote);   // 결과가 없다는 안내는 남김
        else toast(r.message || "조건에 맞는 주차장을 찾지 못했습니다.");
      }
    } catch (e) {
      if (state.showAiNote) note.textContent = e.message;
      else toast(e.message, true);
    } finally {
      setSearching(false);
    }
  }

  /** 검색 중 표시 (안내 박스를 숨겨도 검색 버튼에서 진행 중임을 알 수 있게) */
  function setSearching(on) {
    const btn = $("searchForm").querySelector(".search-btn");
    if (!btn) return;
    btn.classList.toggle("is-busy", on);
    btn.setAttribute("aria-busy", String(on));
    btn.disabled = on;
  }

  function showAiNote(n) {
    const note = $("aiNote");
    if (!state.showAiNote) { note.hidden = true; return; }
    const parts = n.sortable ? n.parts + " → ③ " + sortText(effectiveSort()) : n.parts;
    note.innerHTML = "<b>" + esc(n.engine) + "</b> " + esc(parts).replace(/\n/g, "<br>") + (n.message ? "<br>" + esc(n.message) : "");
    note.hidden = false;
  }

  /** kind: "ai" / "keyword" / "area" */
  function showResults(kind, title, sub, lots, center, extra) {
    state.hasResults = true;
    state.resultsKind = kind;
    const x = extra || {};
    state.results = { kind: kind, title: title, sub: sub || "", lots: lots, aiOrder: x.aiOrder || null, aiBasis: x.aiBasis || "", note: x.note || null };
    // "지도 이동 시 결과 업데이트" 는 이 위치 결과에만 해당 (AI·키워드 검색 결과는 지도를 움직여도 유지)
    $("autoUpdateRow").hidden = kind !== "area";
    $("resultsTitle").textContent = title;
    $("sortBtn").parentElement.hidden = !lots.length;
    renderResultList();
    $("results").hidden = !$("sheet").hidden;
    renderMarkers(lots);
    if (center) moveTo(center);
  }

  // ------------------------------------------------------------ 3단계 정렬 (AI 추천순 / 거리순 / 저렴한순 / 높은가격순)
  const SORTS = [["AI", "AI 추천순"], ["DISTANCE", "거리순"], ["PRICE_ASC", "저렴한순"], ["PRICE_DESC", "높은가격순"]];

  function readSort() {
    try {
      const v = localStorage.getItem("pnc.resultSort");
      return ["AI", "DISTANCE", "PRICE_ASC", "PRICE_DESC"].indexOf(v) >= 0 ? v : "AI";
    } catch (e) {
      return "AI";
    }
  }

  /** AI 추천순은 AI 검색 결과에만 있음 - 키워드·이 위치 결과에서는 거리순으로 보여 줌 */
  function effectiveSort() {
    const kind = state.results ? state.results.kind : "ai";
    return kind !== "ai" && state.sort === "AI" ? "DISTANCE" : state.sort;
  }

  function sortName(v) {
    const f = SORTS.find((s) => s[0] === v);
    return f ? f[1] : "AI 추천순";
  }

  /** AI 안내 ③ 에 쓰는 설명 */
  function sortText(v) {
    if (v !== "AI") return sortName(v);
    const basis = state.results && state.results.aiBasis ? String(state.results.aiBasis).replace(/^.*→\s*/, "") : "";
    return "AI 추천순" + (basis ? " (" + basis + ")" : "");
  }

  function priceTier(l) { return l.free ? 0 : l.hourlyFee > 0 ? 1 : l.dailyFee > 0 ? 2 : 3; }
  function priceValue(l) { return l.free ? 0 : l.hourlyFee > 0 ? l.hourlyFee : l.dailyFee > 0 ? l.dailyFee : 0; }
  function distOf(l) { return l.distanceM === null || l.distanceM === undefined ? 1e12 : l.distanceM; }
  const DESC_RANK = { 1: 0, 2: 1, 0: 2, 3: 3 };   // 높은가격순: 1시간 요금 → 하루 요금만 → 무료 → 요금 정보 없음
  const COMPARE = {
    PRICE_ASC: (a, b) => priceTier(a) - priceTier(b) || priceValue(a) - priceValue(b) || distOf(a) - distOf(b),
    DISTANCE: (a, b) => distOf(a) - distOf(b) || priceTier(a) - priceTier(b) || priceValue(a) - priceValue(b),
    PRICE_DESC: (a, b) => DESC_RANK[priceTier(a)] - DESC_RANK[priceTier(b)] || priceValue(b) - priceValue(a) || distOf(a) - distOf(b)
  };

  function sortLots(lots, sort) {
    const out = lots.slice();
    if (sort === "AI") {
      const order = state.results && state.results.aiOrder;
      if (!order || !order.length) return out;   // 서버가 보낸 AI 추천 순서 그대로
      const at = new Map(order.map((id, i) => [id, i]));
      return out.sort((a, b) => (at.has(a.lotId) ? at.get(a.lotId) : 1e9) - (at.has(b.lotId) ? at.get(b.lotId) : 1e9));
    }
    return out.sort(COMPARE[sort] || COMPARE.DISTANCE);
  }

  function renderResultList() {
    const r = state.results;
    if (!r) return;
    const sort = effectiveSort();
    const lots = sortLots(r.lots, sort);
    $("resultsSub").textContent = r.sub + (sort === "AI" && r.aiBasis ? " · AI 추천 기준: " + r.aiBasis : "");
    // 결과 설명 줄(개수 · 1km · AI 추천 기준)도 분석 안내와 같은 설정으로 숨김 (배포 버전은 숨김)
    $("resultsSub").hidden = !state.showAiNote;
    $("resultsList").innerHTML = lots.length ? lots.map(resultItem).join("")
      : '<li class="r-empty">이 지역에는 주차장 정보가 없습니다. 지도를 옮기거나 축소해 보세요.</li>';
    $("resultsList").scrollTop = 0;
    renderSortMenu();
    if (r.note && r.kind === "ai" && !$("aiNote").hidden) showAiNote(r.note);
  }

  function renderSortMenu() {
    const kind = state.results ? state.results.kind : "ai";
    const cur = effectiveSort();
    $("sortLabel").textContent = sortName(cur);
    $("sortMenu").innerHTML = SORTS.filter((s) => s[0] !== "AI" || kind === "ai").map((s) =>
      '<li role="option" id="sort-' + s[0] + '" data-sort="' + s[0] + '" aria-selected="' + (s[0] === cur) + '">' + s[1] + "</li>").join("");
  }

  function openSortMenu() {
    renderSortMenu();
    const menu = $("sortMenu");
    menu.hidden = false;
    $("sortBtn").setAttribute("aria-expanded", "true");
    setActiveSort(effectiveSort());
    menu.focus();
  }

  function closeSortMenu(focusBtn) {
    if ($("sortMenu").hidden) return;
    $("sortMenu").hidden = true;
    $("sortBtn").setAttribute("aria-expanded", "false");
    if (focusBtn) $("sortBtn").focus();
  }

  function setActiveSort(v) {
    const menu = $("sortMenu");
    menu.querySelectorAll("li").forEach((li) => li.classList.toggle("active", li.dataset.sort === v));
    menu.setAttribute("aria-activedescendant", "sort-" + v);
  }

  function chooseSort(v) {
    state.sort = v;
    try { localStorage.setItem("pnc.resultSort", v); } catch (e) { /* 기억 못 해도 지금 화면에는 적용 */ }
    closeSortMenu(true);
    renderResultList();
    syncStars();
  }

  function bindSort() {
    $("sortBtn").addEventListener("click", () => {
      if ($("sortMenu").hidden) openSortMenu(); else closeSortMenu(true);
    });
    $("sortBtn").addEventListener("keydown", (ev) => {
      if (ev.key === "ArrowDown" || ev.key === "ArrowUp") { ev.preventDefault(); openSortMenu(); }
    });
    $("sortMenu").addEventListener("click", (ev) => {
      const li = ev.target.closest("li[data-sort]");
      if (li) chooseSort(li.dataset.sort);
    });
    $("sortMenu").addEventListener("keydown", (ev) => {
      const items = Array.from($("sortMenu").querySelectorAll("li[data-sort]"));
      const cur = $("sortMenu").querySelector("li.active");
      let i = Math.max(0, items.indexOf(cur));
      if (ev.key === "ArrowDown") { ev.preventDefault(); setActiveSort(items[Math.min(items.length - 1, i + 1)].dataset.sort); }
      else if (ev.key === "ArrowUp") { ev.preventDefault(); setActiveSort(items[Math.max(0, i - 1)].dataset.sort); }
      else if (ev.key === "Home") { ev.preventDefault(); setActiveSort(items[0].dataset.sort); }
      else if (ev.key === "End") { ev.preventDefault(); setActiveSort(items[items.length - 1].dataset.sort); }
      else if (ev.key === "Enter" || ev.key === " ") { ev.preventDefault(); if (cur) chooseSort(cur.dataset.sort); }
      else if (ev.key === "Escape") { ev.preventDefault(); closeSortMenu(true); }
      else if (ev.key === "Tab") closeSortMenu(false);
    });
    document.addEventListener("pointerdown", (ev) => {
      if (!ev.target.closest(".sort-wrap")) closeSortMenu(false);
    });
  }

  /** 검색 결과 한 줄: 이름 / 요금·거리 / 구분·주소 / 운영 상태 / 전화 / 면수  +  오른쪽 [예약] [경로] */
  function resultItem(l) {
    const fees = [];
    if (l.free) fees.push('<span class="r-free">무료</span>');
    else {
      if (l.hourlyFee > 0) fees.push("1시간 <b>" + esc(won(l.hourlyFee)) + "</b>");
      if (l.dailyFee > 0) fees.push("종일 <b>" + esc(won(l.dailyFee)) + "</b>");
      if (!fees.length) fees.push('<span class="r-none">요금 정보 없음</span>');
    }
    const d = l.distanceM;
    const dist = d === null || d === undefined ? "" : (d >= 1000 ? (d / 1000).toFixed(1) + "km" : d + "m");
    const meta = [l.lotCategory, l.lotType, l.address].filter(Boolean).join(" · ");
    const st = operStatus(l.operInfo, new Date());
    const tags = [];
    if (l.totalSpaces > 0) tags.push("총 " + l.totalSpaces + "면");
    tags.push("앱 예약 " + l.reservableSpaces + "면");
    tags.push(l.suvAllowed ? "대형차 가능" : "대형차 불가");
    const name = esc(l.name);
    const route = "https://map.kakao.com/link/to/" + encodeURIComponent(String(l.name).replace(/,/g, " ")) + "," + l.lat + "," + l.lng;
    return '<li class="r-item">'
      + '<button type="button" class="r-main" data-lot="' + l.lotId + '">'
      + '<span class="r-name">' + name + "</span>"
      + '<span class="r-fee num">' + fees.join('<i aria-hidden="true"> · </i>') + (dist ? '<span class="r-dist">' + dist + "</span>" : "") + "</span>"
      + (meta ? '<span class="r-meta">' + esc(meta) + "</span>" : "")
      + (st ? '<span class="r-status ' + (st.open ? "open" : "closed") + '"><b>' + esc(st.head) + "</b>" + (st.tail ? " · " + esc(st.tail) : "") + "</span>" : "")
      + (l.phone ? '<span class="r-phone num">' + esc(l.phone) + "</span>" : "")
      + "</button>"
      + '<div class="r-actions">'
      + '<a class="r-act" href="/reserve.html?lot=' + l.lotId + "&date=" + isoDate(new Date()) + '" aria-label="' + name + ' 예약">'
      + '<span class="r-ico">' + icon("ticket") + "</span><span>예약</span></a>"
      + '<a class="r-act" href="' + esc(route) + '" target="_blank" rel="noopener" aria-label="' + name + ' 길찾기 (카카오맵, 새 창)">'
      + '<span class="r-ico">' + icon("route") + "</span><span>경로</span></a>"
      + "</div>"
      // 면수 줄 오른쪽 끝: 즐겨찾기 별
      + '<div class="r-foot" data-lot="' + l.lotId + '">'
      + '<span class="r-tags">' + esc(tags.join(" · ")) + "</span>"
      + starButton(l.lotId, "r-fav", name)
      + "</div></li>";
  }

  /**
   * 운영시간 문자열("평일 09:00~22:00 / 토 … / 공휴일 …") -> 지금 운영 중인지
   * 오늘이 토요일이면 "토", 일요일이면 "공휴일", 그 밖에는 "평일" 시간을 봄
   */
  function operStatus(info, now) {
    if (!info) return null;
    const day = now.getDay();
    const label = day === 0 ? "공휴일" : day === 6 ? "토" : "평일";
    const m = String(info).match(new RegExp("(?:^|/ )" + label + " (\\d{1,2}):(\\d{2})~(\\d{1,2}):(\\d{2})"));
    if (!m) return null;
    const open = Number(m[1]) * 60 + Number(m[2]);
    const close = Number(m[3]) * 60 + Number(m[4]);
    if ((open === 0 && close >= 23 * 60 + 59) || open === close) return { open: true, head: "24시간 운영", tail: "" };
    const cur = now.getHours() * 60 + now.getMinutes();
    const isOpen = close > open ? (cur >= open && cur < close) : (cur >= open || cur < close);
    return isOpen
      ? { open: true, head: "운영 중", tail: clock(close) + "에 운영 종료" }
      : { open: false, head: "운영 종료", tail: clock(open) + "에 운영 시작" };
  }

  function clock(min) {
    if (min >= 24 * 60) return "자정";
    const h = Math.floor(min / 60), mm = min % 60;
    return (h < 12 ? "오전 " : "오후 ") + (h % 12 === 0 ? 12 : h % 12) + ":" + String(mm).padStart(2, "0");
  }

  /** 검색 결과 목록 닫기 - 지도에는 검색 결과 마커가 남고, 이 지역 주차장은 "이 지역 검색"으로 불러옴 */
  function closeResults() {
    state.searchSeq++;
    clearSavedSearch();
    leaveSearchResults();
    if (state.map) showAreaButton();
  }

  function leaveSearchResults() {
    $("results").hidden = true;
    $("aiNote").hidden = true;
    state.hasResults = false;
    state.resultsKind = null;
    if (state.centerMarker) { state.centerMarker.remove(); state.centerMarker = null; }
  }

  // ------------------------------------------------------------ 검색 결과 저장 (새로고침·절전·서버 재시작 후에도 유지)
  const SAVED_TTL_MS = 12 * 60 * 60 * 1000;   // 12시간 지나면 버림

  function savedKey() {
    const p = auth.profile;
    return "pnc.lastSearch." + (p && p.id ? (p.memberType || "U") + "." + p.id : "anon");
  }

  function saveSearch(data) {
    const c = data.center;
    data.view = c ? { lat: c.lat, lng: c.lng, zoom: 15 } : null;
    data.at = Date.now();
    try { localStorage.setItem(savedKey(), JSON.stringify(data)); } catch (e) { /* 저장 못 해도 화면에서는 유지 */ }
  }

  function readSavedSearch() {
    try {
      const v = JSON.parse(localStorage.getItem(savedKey()) || "null");
      if (!v || !Array.isArray(v.lots) || !v.lots.length || !(Date.now() - v.at < SAVED_TTL_MS)) return null;
      if (v.kind !== "ai" && v.kind !== "keyword") return null;
      return v;
    } catch (e) {
      return null;
    }
  }

  function clearSavedSearch() {
    try { localStorage.removeItem(savedKey()); } catch (e) { /* 무시 */ }
  }

  /** 검색 결과를 띄운 채 지도를 옮긴 위치도 기억 (다시 열면 그 위치로) */
  function rememberView() {
    const v = readSavedSearch();
    if (!v || !state.map) return;
    const c = state.map.center();
    v.view = { lat: c.lat, lng: c.lng, zoom: state.map.zoom ? state.map.zoom() : 15 };
    try { localStorage.setItem(savedKey(), JSON.stringify(v)); } catch (e) { /* 무시 */ }
  }

  function restoreSearch() {
    const v = readSavedSearch();
    if (!v) return false;
    state.searchSeq++;
    setMode(!!v.ai);
    $("searchInput").value = v.query || "";
    if (v.note) showAiNote(v.note);
    showResults(v.kind, v.title, v.sub, v.lots, null, { aiOrder: v.aiOrder, aiBasis: v.aiBasis, note: v.note });
    if (state.map) {
      state.quietUntil = Date.now() + 1500;
      if (v.view) state.map.setView(v.view.lat, v.view.lng, v.view.zoom || 15);
      if (v.center) {
        state.centerMarker = state.map.addMarker({
          lat: v.center.lat, lng: v.center.lng, zIndex: 10,
          html: '<div class="center-pin" title="' + esc(v.center.label || "") + '"></div>'
        });
      }
    }
    return true;
  }

  // ------------------------------------------------------------ 즐겨찾기 (검색창 오른쪽 별 + 검색 결과·상세의 별)
  function num(n) { return Number(n || 0).toLocaleString("ko-KR"); }

  function starButton(lotId, cls, name) {
    const on = state.favIds.has(lotId);
    return '<button type="button" class="' + cls + '" data-fav="' + lotId + '" aria-pressed="' + on + '" aria-label="'
      + (name || "") + (on ? " 즐겨찾기에서 빼기" : " 즐겨찾기에 저장") + '" title="' + (on ? "즐겨찾기에서 빼기" : "즐겨찾기에 저장") + '">'
      + icon("star") + "</button>";
  }

  /** 화면에 떠 있는 별(검색 결과·상세)을 즐겨찾기 상태에 맞춤 */
  function syncStars() {
    document.querySelectorAll("#resultsList [data-fav]").forEach((b) => {
      const on = state.favIds.has(Number(b.dataset.fav));
      b.setAttribute("aria-pressed", String(on));
      b.title = on ? "즐겨찾기에서 빼기" : "즐겨찾기에 저장";
      b.setAttribute("aria-label", b.title);
    });
    const d = state.detail;
    const t = $("lotFav");
    if (d && t) {
      const on = state.favIds.has(d.lotId);
      t.setAttribute("aria-pressed", String(on));
      t.title = on ? "즐겨찾기에서 빼기" : "즐겨찾기에 저장";
      t.setAttribute("aria-label", t.title);
    }
    $("favBtn").classList.toggle("has-favs", state.favIds.size > 0);
  }

  function setFavs(list) {
    state.favs = list || [];
    state.favIds = new Set(state.favs.map((f) => f.lot.lotId));
    syncStars();
    if (!$("favPanel").hidden) renderFavPanel();
  }

  async function loadFavorites() {
    try {
      setFavs((await api("/favorite")).data);
    } catch (e) {
      /* 즐겨찾기를 못 불러와도 지도·검색은 그대로 사용 */
    }
  }

  async function toggleFavorite(lotId) {
    if (!lotId) return;
    const on = state.favIds.has(lotId);
    // 누르자마자 별 모양을 바꾸고, 실패하면 되돌림
    if (on) state.favIds.delete(lotId); else state.favIds.add(lotId);
    syncStars();
    try {
      if (on) {
        await api("/favorite/" + lotId, { method: "DELETE" });
        toast("즐겨찾기에서 뺐습니다.");
      } else {
        await api("/favorite", { method: "POST", body: { lotId: lotId } });
        toast("즐겨찾기에 저장했습니다.");
      }
      await loadFavorites();
    } catch (e) {
      if (on) state.favIds.add(lotId); else state.favIds.delete(lotId);
      syncStars();
      toast(e.message, true);
    }
  }

  function feeText(l) {
    if (l.free) return "무료";
    if (l.hourlyFee > 0) return "1시간 " + won(l.hourlyFee);
    if (l.dailyFee > 0) return "종일 " + won(l.dailyFee);
    return "요금 정보 없음";
  }

  function renderFavPanel() {
    const list = state.favs;
    $("favCount").textContent = list.length ? list.length + "곳 · 저장한 순서" : "";
    $("favEmpty").hidden = list.length > 0;
    $("favList").innerHTML = list.map((f, i) => {
      const l = f.lot;
      const meta = [l.lotCategory, l.address].filter(Boolean).join(" · ");
      return '<li class="fav-item">'
        + '<button type="button" class="f-main" data-open="' + i + '">'
        + '<span class="f-no num">' + (i + 1) + "</span>"
        + '<span class="f-text"><b>' + esc(l.name) + "</b>"
        + '<small><span class="num">' + esc(feeText(l)) + "</span>" + (meta ? " · " + esc(meta) : "") + "</small></span>"
        + "</button>"
        + starButton(l.lotId, "f-star", esc(l.name))
        + "</li>";
    }).join("");
  }

  function openFavPanel() {
    closeHistory();
    renderFavPanel();
    $("favPanel").hidden = false;
    $("favBtn").setAttribute("aria-expanded", "true");
    $("favBtn").setAttribute("aria-label", "즐겨찾기 목록 닫기");
    loadFavorites();   // 열 때마다 오늘 요금으로 새로 고침
  }

  function closeFavPanel() {
    if ($("favPanel").hidden) return;
    $("favPanel").hidden = true;
    $("favBtn").setAttribute("aria-expanded", "false");
    $("favBtn").setAttribute("aria-label", "즐겨찾기 목록 열기");
  }

  /** 즐겨찾기에서 고른 주차장으로 지도를 옮기고 상세를 엶 */
  function focusLot(l) {
    if (state.map) {
      state.quietUntil = Date.now() + 1500;
      $("areaSearch").hidden = true;
      state.map.setView(l.lat, l.lng, 16);
      if (!state.markers.has(l.lotId)) {
        const marker = state.map.addMarker({
          lat: l.lat, lng: l.lng, html: markerHtml(l), zIndex: 120, onClick: () => openLot(l.lotId)
        });
        state.markers.set(l.lotId, { marker: marker, lot: l });
      }
    }
    openLot(l.lotId);
  }

  function bindFavorites() {
    $("favBtn").addEventListener("click", () => {
      if ($("favPanel").hidden) openFavPanel(); else closeFavPanel();
    });
    $("favPanel").addEventListener("click", (ev) => {
      const star = ev.target.closest("button[data-fav]");
      if (star) { toggleFavorite(Number(star.dataset.fav)); return; }
      const open = ev.target.closest("[data-open]");
      if (open) {
        const f = state.favs[Number(open.dataset.open)];
        closeFavPanel();
        if (f) focusLot(f.lot);
      }
    });
    // Esc: 별 버튼에 포커스가 있어도, 목록 안에 있어도 닫힘
    $("searchWrap").addEventListener("keydown", (ev) => {
      if (ev.key === "Escape" && !$("favPanel").hidden) { ev.preventDefault(); closeFavPanel(); $("favBtn").focus(); }
    });
    $("lotFav").addEventListener("click", () => { if (state.detail) toggleFavorite(state.detail.lotId); });
  }

  // ------------------------------------------------------------ 주차장 상세
  async function openLot(lotId) {
    if (!lotId) return;
    try {
      const d = (await api("/parking/" + lotId)).data;
      state.detail = d;
      state.selectedLotId = lotId;
      state.selectedDate = d.fee && d.fee.date ? d.fee.date : isoDate(new Date());
      state.selectedFee = d.fee;
      refreshMarkerStyles();
      renderDetail();
      $("datePick").hidden = true;
      $("calBtn").setAttribute("aria-expanded", "false");
      $("results").hidden = true;
      $("sheet").hidden = false;
      loadStatus(lotId);
    } catch (e) {
      toast(e.message, true);
    }
  }

  function renderDetail() {
    const d = state.detail;
    $("lotName").textContent = d.name;
    $("lotAddr").textContent = d.address || "";
    const badges = [];
    if (d.lotCategory) badges.push('<span class="badge sign">' + esc(d.lotCategory) + "</span>");
    if (d.lotType) badges.push('<span class="badge">' + esc(d.lotType) + "</span>");
    badges.push('<span class="badge">총 ' + d.totalSpaces + "면, 앱 예약 " + d.reservableSpaces + "면</span>");
    badges.push(d.suvAllowed ? '<span class="badge ok">대형차 가능</span>' : '<span class="badge warn">대형차 불가</span>');
    if (d.realtimeLinked) badges.push('<span class="badge ok">실시간 잔여면</span>');
    $("lotBadges").innerHTML = badges.join("");
    syncStars();
    config().then((c) => { if (state.detail === d) $("lotOvertime").textContent = PNC.overtimeRuleText(d, c); })
      .catch(() => { $("lotOvertime").textContent = PNC.overtimeRuleText(d, null); });
    renderFee();
  }

  function renderFee() {
    const d = state.detail;
    const f = state.selectedFee || d.fee;
    const today = isoDate(new Date());
    $("feeDate").textContent = (f.date === today ? "오늘" : dateLabel(f.date)) + " 기준 요금";
    $("feeHourly").textContent = d.free ? "무료" : won(f.hourlyFee);
    $("feeDaily").textContent = d.free ? "무료" : (f.dailyFee > 0 ? won(f.dailyFee) : "종일권 없음");
  }

  async function loadStatus(lotId) {
    const el = $("lotStatus");
    el.textContent = "";
    try {
      const s = (await api("/parking/" + lotId + "/status")).data;
      if (state.selectedLotId !== lotId) return;
      const full = s.remainingReservableNow <= 0;
      let text = "지금 예약 가능 " + s.remainingReservableNow + "면 / " + s.reservableSpaces + "면";
      if (s.source === "KOTSA_REALTIME" && s.realtimeAvailable !== null) {
        text += ", 현장 잔여 " + s.realtimeAvailable + "면 (실시간)";
      }
      el.innerHTML = '<span class="dot' + (full ? " full" : "") + '"></span><span>' + esc(text) + "</span>";
    } catch (e) {
      el.innerHTML = '<span class="dot full"></span><span>잔여 정보를 불러오지 못했습니다.</span>';
    }
  }

  function closeSheet() {
    $("sheet").hidden = true;
    state.selectedLotId = null;
    state.detail = null;
    refreshMarkerStyles();
    if (state.hasResults) $("results").hidden = false;
  }

  // ------------------------------------------------------------ 캘린더: 월/일 입력 -> 적용 -> 요금 변경
  function toggleDatePick() {
    const open = $("datePick").hidden;
    $("datePick").hidden = !open;
    $("calBtn").setAttribute("aria-expanded", String(open));
    if (open) {
      const d = new Date(state.selectedDate + "T00:00:00");
      $("pickMonth").value = d.getMonth() + 1;
      $("pickDay").value = d.getDate();
      fieldMsg($("pickMsg"), "");
      $("pickMonth").focus();
    }
  }

  /** 월/일 -> 날짜. 오늘보다 앞이면 내년으로 봄 */
  function resolveDate(month, day) {
    const today = new Date(); today.setHours(0, 0, 0, 0);
    let d = new Date(today.getFullYear(), month - 1, day);
    if (d.getMonth() !== month - 1 || d.getDate() !== day) return null;   // 2월 30일 같은 날짜
    if (d < today) d = new Date(today.getFullYear() + 1, month - 1, day);
    if (d.getMonth() !== month - 1) return null;
    return d;
  }

  async function applyDate() {
    const m = Number($("pickMonth").value), day = Number($("pickDay").value);
    if (!Number.isInteger(m) || m < 1 || m > 12 || !Number.isInteger(day) || day < 1 || day > 31) {
      fieldMsg($("pickMsg"), "월은 1~12, 일은 1~31 사이로 입력하세요.", "err");
      return;
    }
    const d = resolveDate(m, day);
    if (!d) { fieldMsg($("pickMsg"), m + "월에는 " + day + "일이 없습니다.", "err"); return; }
    const iso = isoDate(d);
    const lot = state.detail;
    try {
      let fee = (lot.upcomingFees || []).find((f) => f.date === iso);
      if (!fee) fee = (await api("/parking/" + lot.lotId + "?date=" + iso)).data.fee;
      if (!state.detail || state.detail.lotId !== lot.lotId) return;
      state.selectedDate = iso;
      state.selectedFee = fee;
      renderFee();
      fieldMsg($("pickMsg"), dateLabel(iso) + " 요금으로 바꿨습니다.", "ok");
    } catch (e) {
      fieldMsg($("pickMsg"), e.message, "err");
    }
  }

  document.addEventListener("DOMContentLoaded", init);
})();
