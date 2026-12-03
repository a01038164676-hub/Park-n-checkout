/*
 * 과거예약조회: 출차 완료 또는 이용 종료 후 6시간이 지난 예약
 * [선택] -> 선택 모드: 왼쪽 뒤로가기 -> [취소], 오른쪽 [선택] -> [전체선택], 맨 아래 [삭제]
 */
(function () {
  "use strict";
  const { api, esc, message, confirmBox, toast, config, requireLogin, reservationCard } = window.PNC;
  if (!requireLogin()) return;

  const $ = (id) => document.getElementById(id);
  const state = { list: [], selecting: false, selected: new Set() };

  async function load() {
    try {
      state.list = (await api("/reservation/my?scope=past")).data || [];
    } catch (e) {
      state.list = [];
      $("list").innerHTML = '<p class="empty">' + esc(e.message) + "</p>";
      $("selBtn").hidden = true;
      return;
    }
    // 삭제된 예약은 선택 목록에서도 빼기
    const ids = new Set(state.list.map((r) => r.reservationId));
    state.selected.forEach((id) => { if (!ids.has(id)) state.selected.delete(id); });
    if (!state.list.length && state.selecting) setSelecting(false);
    render();
  }

  function render() {
    const box = $("list");
    if (!state.list.length) {
      box.innerHTML = '<p class="empty">과거 예약이 없습니다.</p>';
    } else {
      box.innerHTML = state.list.map((r) =>
        reservationCard(r, { selectable: state.selecting, selected: state.selected.has(r.reservationId) })).join("");
    }
    syncBar();
  }

  function syncBar() {
    const s = state.selecting;
    $("backBtn").hidden = s;
    $("cancelSel").hidden = !s;
    $("selBtn").hidden = s || !state.list.length;
    $("allBtn").hidden = !s;
    $("delBar").hidden = !s;
    const n = state.selected.size;
    $("delBtn").disabled = n === 0;
    $("delBtn").textContent = n ? "삭제 (" + n + ")" : "삭제";
    const all = state.list.length > 0 && n === state.list.length;
    $("allBtn").textContent = all ? "전체해제" : "전체선택";
    $("barTitle").textContent = s ? (n ? n + "개 선택" : "예약 선택") : "과거예약조회";
  }

  function setSelecting(on) {
    state.selecting = on;
    if (!on) state.selected.clear();
    render();
  }

  function toggle(id) {
    if (state.selected.has(id)) state.selected.delete(id); else state.selected.add(id);
    const card = $("list").querySelector('[data-select="' + id + '"]');
    if (card) card.setAttribute("aria-checked", String(state.selected.has(id)));
    syncBar();
  }

  function toggleAll() {
    const all = state.selected.size === state.list.length;
    state.selected.clear();
    if (!all) state.list.forEach((r) => state.selected.add(r.reservationId));
    render();
  }

  async function remove() {
    const ids = Array.from(state.selected);
    if (!ids.length) return;
    if (!await confirmBox("선택한 예약 " + ids.length + "건을 삭제할까요?\n삭제한 기록은 다시 볼 수 없습니다.", "삭제", "닫기")) return;
    $("delBtn").disabled = true;
    try {
      const res = await api("/reservation/history/delete", { method: "POST", body: { reservationIds: ids } });
      toast(res.message || "삭제했습니다.");
      setSelecting(false);
    } catch (e) {
      await message(e.message);
    }
    load();
  }

  async function showRule() {
    let hours = 6;
    try { hours = (await config()).historyAfterHours || 6; } catch (e) { /* 기본값 */ }
    $("note").textContent = "출차를 마쳤거나 취소한 예약은 바로, 그 밖의 예약은 이용 시간이 끝난 지 " + hours + "시간이 지나면 여기로 옮겨집니다.";
  }

  $("selBtn").addEventListener("click", () => setSelecting(true));
  $("cancelSel").addEventListener("click", () => setSelecting(false));
  $("allBtn").addEventListener("click", toggleAll);
  $("delBtn").addEventListener("click", remove);
  $("list").addEventListener("click", (ev) => {
    const card = ev.target.closest("[data-select]");
    if (card && state.selecting) toggle(Number(card.dataset.select));
  });
  $("list").addEventListener("keydown", (ev) => {
    const card = ev.target.closest("[data-select]");
    if (card && state.selecting && (ev.key === " " || ev.key === "Enter")) { ev.preventDefault(); toggle(Number(card.dataset.select)); }
  });
  load();
  showRule();
})();
