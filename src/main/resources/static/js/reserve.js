/* 예약 화면: 방문 날짜·이용 시간·차량 번호·선불/후불·결제 정보 -> 정산하기(선불) / 예약하기(후불) */
(function () {
  "use strict";
  const { api, won, esc, pad, isoDate, dateLabel, message, carTypeOptions, registerCard, requireLogin } = window.PNC;
  if (!requireLogin()) return;

  const $ = (id) => document.getElementById(id);
  const params = new URLSearchParams(location.search);
  const lotId = Number(params.get("lot"));
  const state = { lot: null, cards: [], quote: null, quoteTimer: null, lastPay: "", view: "form" };

  // ------------------------------------------------------------ 초기화
  async function init() {
    bind();
    if (!lotId) { await message("주차장을 먼저 선택해 주세요."); location.href = "/main.html"; return; }
    try {
      state.lot = (await api("/parking/" + lotId)).data;
    } catch (e) {
      await message(e.message);
      location.href = "/main.html";
      return;
    }
    $("lotName").textContent = state.lot.name;
    $("lotAddr").textContent = state.lot.address || "";

    const today = new Date();
    const max = new Date(); max.setDate(max.getDate() + 60);
    $("rDate").min = isoDate(today);
    $("rDate").max = isoDate(max);
    const wanted = params.get("date");
    $("rDate").value = wanted && wanted >= $("rDate").min && wanted <= $("rDate").max ? wanted : isoDate(today);
    fillStartHours(params.get("start"));
    fillHours(params.get("hours"));
    if (params.get("timing") === "POSTPAY") document.querySelector('input[name="payTiming"][value="POSTPAY"]').checked = true;

    let carType = params.get("carType") || "";
    let carNumber = params.get("car") || "";
    try {
      const me = (await api("/user/me")).data;
      if (!carNumber && me.carNumber) carNumber = me.carNumber;
      if (!carType && me.carType && me.carType !== "GENERAL") carType = me.carType;
    } catch (e) { /* 내 정보가 없어도 예약 화면은 사용 가능 */ }
    $("rCarType").innerHTML = carTypeOptions(carType || "MIDSIZE");
    $("rCarNumber").value = carNumber;

    showOvertimeRule();
    await loadCards(params.get("pay"));
    syncTiming();
    scheduleQuote();
  }

  function bind() {
    $("backBtn").addEventListener("click", () => {
      if (state.view === "fail") { showForm(); return; }
      location.href = state.view === "ok" ? "/main.html" : "/main.html?lot=" + lotId;
    });
    $("rDate").addEventListener("change", () => { fillStartHours(); fillHours(); scheduleQuote(); });
    $("rStart").addEventListener("change", () => { fillHours(); scheduleQuote(); });
    $("rHours").addEventListener("change", scheduleQuote);
    $("rCarType").addEventListener("change", scheduleQuote);
    document.querySelectorAll('input[name="payTiming"]').forEach((r) => r.addEventListener("change", syncTiming));
    $("rPay").addEventListener("change", onPayChange);
    $("submitBtn").addEventListener("click", submit);
    $("failBack").addEventListener("click", showForm);
    $("reserveForm").addEventListener("submit", (ev) => { ev.preventDefault(); submit(); });
  }

  /** 이 주차장의 초과 요금 기준 표시 */
  async function showOvertimeRule() {
    let c = null;
    try { c = await window.PNC.config(); } catch (e) { /* 기본값 사용 */ }
    $("overtimeNote").textContent = window.PNC.overtimeRuleText(state.lot, c) + " 후불 카드·선불은 등록 카드로 자동 결제됩니다.";
  }

  // ------------------------------------------------------------ 시간 선택
  function fillStartHours(preferred) {
    const sel = $("rStart");
    const prev = preferred !== undefined && preferred !== null ? Number(preferred) : (sel.value === "" ? NaN : Number(sel.value));
    const now = new Date();
    const isToday = $("rDate").value === isoDate(now);
    const from = isToday ? now.getHours() : 0;
    let html = "";
    for (let h = from; h <= 23; h++) html += '<option value="' + h + '">' + pad(h) + ":00</option>";
    sel.innerHTML = html;
    const fallback = isToday ? Math.min(23, from + (now.getMinutes() > 0 ? 1 : 0)) : 9;
    sel.value = String(!isNaN(prev) && prev >= from && prev <= 23 ? prev : fallback);
    if (sel.selectedIndex < 0) sel.selectedIndex = 0;
  }

  /** 이용 시간: 1시간 단위, 당일 24시까지 */
  function fillHours(preferred) {
    const sel = $("rHours");
    const prev = Number(preferred || sel.value) || 2;
    const start = Number($("rStart").value) || 0;
    const maxH = 24 - start;
    let html = "";
    for (let h = 1; h <= maxH; h++) html += '<option value="' + h + '">' + h + "시간</option>";
    sel.innerHTML = html;
    sel.value = String(Math.min(prev, maxH));
  }

  // ------------------------------------------------------------ 결제 정보
  function timing() { return document.querySelector('input[name="payTiming"]:checked').value; }

  async function loadCards(preferred) {
    try {
      state.cards = (await api("/payment/card")).data || [];
    } catch (e) {
      state.cards = [];
    }
    renderPayOptions(preferred);
  }

  /** 등록된 결제수단 + 현장결제(후불만) + 결제수단 추가 */
  function renderPayOptions(preferred) {
    const sel = $("rPay");
    const keep = preferred || sel.value;
    const post = timing() === "POSTPAY";
    let html = '<option value="">결제 정보를 선택하세요</option>';
    html += state.cards.map((c) => '<option value="card:' + c.methodId + '">'
      + esc((c.cardCompany || "카드") + " " + (c.cardNumber || "")) + "</option>").join("");
    if (post) html += '<option value="onsite">현장결제 (출차할 때 주차장에서)</option>';
    html += '<option value="add">+ 결제수단 추가</option>';
    sel.innerHTML = html;
    const values = Array.from(sel.options).map((o) => o.value);
    if (keep && keep !== "add" && values.includes(keep)) sel.value = keep;
    else if (state.cards.length) sel.value = "card:" + state.cards[0].methodId;
    else sel.value = "";
    state.lastPay = sel.value;
    syncPayHint();
  }

  function syncTiming() {
    const post = timing() === "POSTPAY";
    renderPayOptions();
    // 기획안: 선불이면 "정산하기", 후불이면 "예약하기"
    $("submitBtn").textContent = post ? "예약하기" : "정산하기";
  }

  function syncPayHint() {
    const v = $("rPay").value;
    const post = timing() === "POSTPAY";
    let hint = "";
    if (v.startsWith("card:")) hint = post ? "출차할 때 이 카드로 이용 요금이 자동 결제됩니다." : "정산하기를 누르면 이 카드로 바로 결제됩니다.";
    else if (v === "onsite") hint = "출차할 때 주차장에서 직접 결제합니다. 초과 요금도 현장에서 냅니다.";
    else if (!state.cards.length) hint = post ? "등록된 카드가 없습니다. 현장결제를 고르거나 결제수단을 추가하세요." : "선불은 등록된 카드로만 결제할 수 있습니다. 결제수단을 추가하세요.";
    $("payHint").textContent = hint;
  }

  async function onPayChange() {
    const sel = $("rPay");
    if (sel.value !== "add") { state.lastPay = sel.value; syncPayHint(); return; }
    sel.value = state.lastPay;   // 결제창을 닫으면 원래 선택으로
    const back = "/reserve.html?" + new URLSearchParams({
      lot: lotId, date: $("rDate").value, start: $("rStart").value, hours: $("rHours").value,
      timing: timing(), carType: $("rCarType").value, car: $("rCarNumber").value.trim()
    }).toString();
    try {
      await registerCard(back);
    } catch (e) {
      if (e && e.code !== "USER_CANCEL") await message(e.message || "카드 등록 창을 열지 못했습니다.");
    }
  }

  // ------------------------------------------------------------ 요금 미리보기
  function scheduleQuote() {
    clearTimeout(state.quoteTimer);
    state.quoteTimer = setTimeout(loadQuote, 200);
  }

  async function loadQuote() {
    const box = $("quoteBox");
    if (!$("rDate").value || !$("rHours").value) return;
    const qs = new URLSearchParams({
      lotId: lotId, visitDate: $("rDate").value, usageHours: $("rHours").value, carType: $("rCarType").value
    });
    try {
      const q = (await api("/reservation/quote?" + qs.toString())).data;
      state.quote = q;
      let html = '<div class="line"><span>기본 요금 (' + q.usageHours + '시간)</span><span class="num">' + won(q.baseFee) + "</span></div>";
      q.appliedDiscounts.forEach((d) => {
        html += '<div class="line disc"><span>' + esc(d.name) + " " + d.rate + '%</span><span class="num">적용</span></div>';
      });
      if (q.discountAmount > 0) {
        html += '<div class="line disc"><span>할인 합계</span><span class="num">-' + won(q.discountAmount) + "</span></div>";
      }
      html += '<div class="line total"><span>결제 예정 금액</span><span class="num">' + won(q.totalFee) + "</span></div>";
      box.innerHTML = html;
    } catch (e) {
      state.quote = null;
      box.textContent = e.message;
    }
  }

  // ------------------------------------------------------------ 정산하기 / 예약하기
  async function submit() {
    const post = timing() === "POSTPAY";
    const pay = $("rPay").value;
    const carNumber = $("rCarNumber").value.trim();
    if (!$("rDate").value) { await message("방문 날짜를 선택하세요."); return; }
    if (!carNumber) { await message("차량 번호를 입력하세요."); $("rCarNumber").focus(); return; }
    const free = state.quote && state.quote.totalFee === 0;
    if (!pay && !free) { await message("결제 정보를 선택하세요."); $("rPay").focus(); return; }

    const body = {
      lotId: lotId,
      visitDate: $("rDate").value,
      startHour: Number($("rStart").value),
      usageHours: Number($("rHours").value),
      carNumber: carNumber,
      carType: $("rCarType").value,
      payTiming: post ? "POSTPAY" : "PREPAY",
      payMethod: pay === "onsite" ? "ONSITE" : "CARD"
    };
    if (pay.startsWith("card:")) body.methodId = Number(pay.slice(5));

    const btn = $("submitBtn");
    btn.disabled = true;
    try {
      const res = await api("/reservation", { method: "POST", body: body });
      showOk(post, res.message, res.data);
    } catch (e) {
      const paymentError = e.status === 402 || ["PAYMENT_FAILED", "PAYMENT_METHOD_REQUIRED", "PAYMENT_METHOD_NOT_FOUND",
        "CUSTOMER_KEY_MISMATCH"].includes(e.code);
      showFail(paymentError ? "결제 오류" : "예약 실패", e.message);
    } finally {
      btn.disabled = false;
    }
  }

  function setView(view) {
    state.view = view;
    $("formView").hidden = view !== "form";
    $("formFoot").hidden = view !== "form";
    $("resultView").hidden = view === "form";
    $("okFoot").hidden = view !== "ok";
    $("failFoot").hidden = view !== "fail";
    window.scrollTo(0, 0);
  }

  function showForm() {
    setView("form");
    $("barTitle").textContent = "예약";
    loadCards($("rPay").value);
  }

  function showOk(post, msg, r) {
    $("resultBox").classList.remove("fail");
    $("resultMark").textContent = "P";
    $("resultTitle").textContent = post ? "예약 완료" : "정산 완료";
    $("barTitle").textContent = post ? "예약 완료" : "정산 완료";
    $("resultReason").textContent = msg || "";
    const payText = $("rPay").selectedOptions[0] ? $("rPay").selectedOptions[0].textContent : "-";
    const rows = [
      ["주차장", r.lotName],
      ["예약 일자", dateLabel(r.visitDate)],
      ["이용 시간", pad(r.startHour) + ":00 ~ " + pad(r.startHour + r.usageHours) + ":00 (" + r.usageHours + "시간)"],
      ["차량 번호", r.carNumber || "-"],
      ["결제 방식", (r.payTiming === "POSTPAY" ? "후불, " : "선불, ") + (r.payMethod === "ONSITE" ? "현장결제" : payText)],
      [post ? "예정 금액" : "결제 금액", won(r.totalFee)]
    ];
    $("resultSummary").innerHTML = rows.map(([k, v]) => "<div><dt>" + esc(k) + "</dt><dd>" + esc(v) + "</dd></div>").join("");
    $("resultSummary").hidden = false;
    setView("ok");
  }

  function showFail(title, reason) {
    $("resultBox").classList.add("fail");
    $("resultMark").textContent = "!";
    $("resultTitle").textContent = title;
    $("barTitle").textContent = title;
    $("resultReason").textContent = reason || "알 수 없는 오류가 발생했습니다.";
    $("resultSummary").hidden = true;
    setView("fail");
  }

  document.addEventListener("DOMContentLoaded", init);
  window.addEventListener("pageshow", (ev) => { if (ev.persisted && state.view === "form") loadCards($("rPay").value); });
})();
