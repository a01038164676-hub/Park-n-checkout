/* 설정: 내 정보 / 차량 정보 / 결제수단 관리 / 비밀번호 변경 / 로그아웃 */
(function () {
  "use strict";
  const { api, esc, message, confirmBox, toast, fieldMsg, carTypeOptions, registerCard, logout, requireLogin } = window.PNC;
  if (!requireLogin()) return;

  const $ = (id) => document.getElementById(id);
  let checkedPw = null;

  async function loadMe() {
    try {
      const me = (await api("/user/me")).data;
      const guest = me.memberType !== "USER";
      $("profileCard").hidden = guest;
      $("pwCard").hidden = guest;
      if (!guest) {
        $("meName").textContent = me.name;
        $("meId").textContent = me.id;
        $("meJoined").textContent = me.joinedAt || "-";
        $("pBirth").value = me.birthDate || "";
        $("pPhone").value = me.phone || "";
        $("pEmail").value = me.email || "";
      }
      $("cType").innerHTML = carTypeOptions(me.carType && me.carType !== "GENERAL" ? me.carType : "", "선택하세요");
      $("cNumber").value = me.carNumber || "";
    } catch (e) {
      toast(e.message, true);
    }
  }

  async function saveProfile(ev) {
    ev.preventDefault();
    const phone = $("pPhone").value.trim(), email = $("pEmail").value.trim();
    if (!phone || !email) { await message("전화번호와 이메일을 입력하세요."); return; }
    try {
      const res = await api("/user/profile", { method: "PUT", body: { phone: phone, email: email, birthDate: $("pBirth").value || null } });
      await message(res.message || "내 정보가 저장되었습니다.");
      loadMe();
    } catch (e) {
      await message(e.message);
    }
  }

  async function saveCar(ev) {
    ev.preventDefault();
    const number = $("cNumber").value.trim();
    if (!$("cType").value || !number) { await message("차종과 차량 번호를 입력하세요."); return; }
    try {
      const res = await api("/user/car", { method: "POST", body: { carNumber: number, carType: $("cType").value } });
      await message(res.message || "차량 정보가 저장되었습니다.");
    } catch (e) {
      await message(e.message);
    }
  }

  async function loadCards() {
    const box = $("cards");
    try {
      const cards = (await api("/payment/card")).data || [];
      box.innerHTML = cards.length
        ? cards.map((c) => '<div class="card-item"><span><b>' + esc(c.cardCompany || "카드") + "</b> "
          + esc(c.cardNumber || "") + '</span><button type="button" class="btn btn-danger btn-sm" data-del="' + c.methodId + '">삭제</button></div>').join("")
        : '<p class="empty">등록된 카드가 없습니다.</p>';
      box.querySelectorAll("[data-del]").forEach((b) => b.addEventListener("click", async () => {
        if (!await confirmBox("이 카드를 삭제할까요?", "삭제", "닫기")) return;
        try {
          await api("/payment/card/" + b.dataset.del, { method: "DELETE" });
          toast("카드를 삭제했습니다.");
          loadCards();
        } catch (e) {
          await message(e.message);
        }
      }));
    } catch (e) {
      box.innerHTML = '<p class="empty">' + esc(e.message) + "</p>";
    }
  }

  async function addCard() {
    try {
      await registerCard("/settings.html");
    } catch (e) {
      if (e && e.code !== "USER_CANCEL") await message(e.message || "카드 등록 창을 열지 못했습니다.");
    }
  }

  async function checkPw() {
    const pw = $("newPw").value;
    if (!pw) { fieldMsg($("pwMsg"), "새 비밀번호를 입력하세요.", "err"); return; }
    try {
      const d = (await api("/user/password/check", { method: "POST", body: { newPassword: pw } })).data;
      checkedPw = d.usable ? pw : null;
      fieldMsg($("pwMsg"), d.message, d.usable ? "ok" : "err");
    } catch (e) {
      checkedPw = null;
      fieldMsg($("pwMsg"), e.message, "err");
    }
  }

  function resetPw() {
    $("pwForm").reset();
    checkedPw = null;
    fieldMsg($("pwMsg"), "");
  }

  async function changePw(ev) {
    ev.preventDefault();
    const cur = $("curPw").value, pw = $("newPw").value, pw2 = $("newPw2").value;
    if (!cur) { await message("현재 비밀번호를 입력하세요."); return; }
    if (!pw || pw !== pw2) { await message("일치하지 않습니다. 다시 작성해주세요"); resetPw(); return; }
    if (checkedPw !== pw) { await message("새 비밀번호의 중복확인을 먼저 해주세요."); return; }
    try {
      const res = await api("/user/password", { method: "PUT", body: { currentPassword: cur, newPassword: pw, newPasswordConfirm: pw2 } });
      await message(res.message || "비밀번호가 변경되었습니다.");
      resetPw();
    } catch (e) {
      await message(e.message);
    }
  }

  $("profileForm").addEventListener("submit", saveProfile);
  $("carForm").addEventListener("submit", saveCar);
  $("addCard").addEventListener("click", addCard);
  $("checkPw").addEventListener("click", checkPw);
  $("newPw").addEventListener("input", () => { checkedPw = null; fieldMsg($("pwMsg"), ""); });
  $("pwForm").addEventListener("submit", changePw);
  $("logoutBtn").addEventListener("click", async () => {
    if (await confirmBox(PNC.logoutQuestion(), "로그아웃", "취소")) logout("/");
  });

  loadMe();
  loadCards();
})();
