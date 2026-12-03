/* 나의 예약: 들어오면 바로 진행 중·예정 예약을 보여줌 (출차 완료 / 이용 종료 후 6시간 지난 예약은 과거예약조회로) */
(function () {
  "use strict";
  const { api, won, esc, dateTimeLabel, message, confirmBox, config, requireLogin, reservationCard } = window.PNC;
  if (!requireLogin()) return;

  const $ = (id) => document.getElementById(id);
  let list = [];
  let checkoutTarget = null;

  async function load() {
    const box = $("list");
    try {
      list = (await api("/reservation/my?scope=current")).data || [];
      // 기획안: 진행 중인 예약이 없으면 아무것도 표시하지 않음
      box.innerHTML = list.map((r) => reservationCard(r, { actions: true })).join("");
      box.querySelectorAll("[data-cancel]").forEach((b) => b.addEventListener("click", () => cancel(Number(b.dataset.cancel))));
      box.querySelectorAll("[data-checkout]").forEach((b) => b.addEventListener("click", () =>
        openCheckout(list.find((r) => r.reservationId === Number(b.dataset.checkout)))));
    } catch (e) {
      box.innerHTML = '<p class="empty">' + esc(e.message) + "</p>";
    }
  }

  async function cancel(id) {
    if (!await confirmBox("예약을 취소할까요?\n선불로 결제한 금액은 결제 취소(환불)됩니다.", "예약 취소", "닫기")) return;
    try {
      const res = await api("/reservation/" + id + "/cancel", { method: "PUT" });
      await message(res.message || "예약이 취소되었습니다.");
    } catch (e) {
      await message(e.message);
    }
    load();
  }

  function openCheckout(r) {
    if (!r) return;
    checkoutTarget = r;
    $("checkoutInfo").textContent = r.lotName + ", 예약 종료 " + dateTimeLabel(r.endAt);
    $("exitTime").value = "";
    $("checkoutForm").hidden = false;
    $("checkoutResult").hidden = true;
    $("overtimeRule").textContent = "";
    showOvertimeRule(r.lotId);
    $("checkoutDialog").showModal();
  }

  async function submitCheckout(ev) {
    ev.preventDefault();
    if (!checkoutTarget) return;
    const body = { reservationId: checkoutTarget.reservationId };
    const v = $("exitTime").value;
    if (v) body.exitTime = v.length === 16 ? v + ":00" : v;
    let ok = false, title = "", msg = "";
    try {
      const res = await api("/payment/checkout", { method: "POST", body: body });
      ok = true; title = "출차 완료"; msg = res.message;
    } catch (e) {
      title = "정산하지 못했습니다"; msg = e.message;
    }
    $("checkoutForm").hidden = true;
    const box = $("checkoutResult");
    box.hidden = false;
    box.classList.toggle("fail", !ok);
    $("coMark").textContent = ok ? "P" : "!";
    $("coTitle").textContent = title;
    $("coMsg").textContent = msg;
    load();
  }

  /** 출차 정산 창: 그 주차장의 초과 요금 기준 표시 */
  async function showOvertimeRule(lotId) {
    let c = null, lot = null;
    try { c = await config(); } catch (e) { /* 기본값 */ }
    try { lot = (await api("/parking/" + lotId)).data; } catch (e) { /* 주차장 정보 없이 일반 안내 */ }
    $("overtimeRule").textContent = window.PNC.overtimeRuleText(lot, c) + " (시연용: 예약 종료보다 늦은 시각을 넣어 보세요)";
  }

  $("closeCheckout").addEventListener("click", () => $("checkoutDialog").close());
  $("coClose").addEventListener("click", () => $("checkoutDialog").close());
  $("checkoutForm").addEventListener("submit", submitCheckout);
  load();
})();
