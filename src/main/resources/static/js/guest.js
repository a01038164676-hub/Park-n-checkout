/* 비회원 인증 (휴대폰 문자) */
(function () {
  "use strict";
  const { api, auth, message, carTypeOptions } = window.PNC;
  const $ = (id) => document.getElementById(id);

  if (auth.isLoggedIn()) { location.replace("/main.html"); return; }
  $("carType").innerHTML = carTypeOptions("MIDSIZE");

  $("sendSms").addEventListener("click", async () => {
    const phone = $("phone").value.trim();
    if (!/^[0-9-]{9,15}$/.test(phone)) { await message("휴대폰 번호를 확인해 주세요. (예: 010-1234-5678)"); return; }
    try {
      const d = (await api("/auth/guest/sms/send", { method: "POST", body: { phone: phone } })).data;
      $("devCode").hidden = !d.devCode;
      $("devCode").textContent = d.devCode ? "개발 모드 인증번호: " + d.devCode : "";
      PNC.toast("인증번호를 보냈습니다. " + d.validMinutes + "분 안에 입력하세요.");
      $("code").focus();
    } catch (e) {
      await message(e.message);
    }
  });

  async function start() {
    const phone = $("phone").value.trim();
    const code = $("code").value.trim();
    if (!phone || !code) { await message("휴대폰 번호와 인증번호를 입력하세요."); return; }
    try {
      const res = await api("/auth/signup", {
        method: "POST",
        body: { memberType: "GUEST", phone: phone, verificationCode: code, carNumber: $("carNumber").value.trim() || null, carType: $("carType").value }
      });
      auth.save(res.data);
      location.href = "/main.html";
    } catch (e) {
      await message(e.message);
    }
  }

  $("guestBtn").addEventListener("click", start);
  $("guestForm").addEventListener("submit", (ev) => { ev.preventDefault(); start(); });
})();
