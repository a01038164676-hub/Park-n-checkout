/* 아이디 찾기: 이름 + 이메일 -> 코드 보내기 -> 코드 확인 -> 확인(아이디 조회 화면) */
(function () {
  "use strict";
  const { api, message, fieldMsg } = window.PNC;
  const $ = (id) => document.getElementById(id);
  const state = { sentEmail: null, token: null };

  function resetVerification() {
    state.token = null;
    fieldMsg($("codeMsg"), "");
  }

  function resetAll() {
    $("findIdForm").reset();
    state.sentEmail = null;
    resetVerification();
    $("sendInfo").hidden = true;
    $("devCode").hidden = true;
    $("name").focus();
  }

  async function sendCode() {
    const name = $("name").value.trim();
    const email = $("email").value.trim();
    if (!name || !email) { await message("이름과 이메일을 입력하세요."); return; }
    const btn = $("sendCode");
    btn.disabled = true;
    try {
      const d = (await api("/auth/find/id/code", { method: "POST", body: { name: name, email: email } })).data;
      state.sentEmail = email.toLowerCase();
      resetVerification();
      let info = d.target + " (으)로 코드를 보냈습니다. " + d.validMinutes + "분 안에 입력하세요.";
      if (!d.mailSent) info += " (메일 서버가 설정되지 않아 실제 메일은 발송되지 않았습니다)";
      $("sendInfo").textContent = info;
      $("sendInfo").hidden = false;
      $("devCode").hidden = !d.devCode;
      $("devCode").textContent = d.devCode ? "개발 모드 코드: " + d.devCode : "";
      $("sendCode").textContent = "다시 보내기";
      $("code").focus();
    } catch (e) {
      await message(e.message);
    } finally {
      btn.disabled = false;
    }
  }

  async function checkCode() {
    const code = $("code").value.trim();
    if (!state.sentEmail) { fieldMsg($("codeMsg"), "먼저 코드 보내기를 눌러 주세요.", "err"); return; }
    if (!code) { fieldMsg($("codeMsg"), "코드를 입력하세요.", "err"); return; }
    try {
      const d = (await api("/auth/find/id/verify", { method: "POST", body: { email: state.sentEmail, code: code } })).data;
      state.token = d.verified ? d.verifyToken : null;
      fieldMsg($("codeMsg"), d.verified ? "확인되었습니다." : "일치하지 않습니다. 이메일을 확인하세요", d.verified ? "ok" : "err");
    } catch (e) {
      state.token = null;
      fieldMsg($("codeMsg"), e.message, "err");
    }
  }

  async function fail() {
    await message("정보가 일치하지 않습니다. 다시 작성해주세요");
    resetAll();
  }

  /** 오른쪽 아래 확인: "확인되었습니다" 상태일 때만 아이디 조회 화면으로 */
  async function submit() {
    const verified = !!state.token && $("codeMsg").classList.contains("ok");
    const email = $("email").value.trim().toLowerCase();
    if (!verified || email !== state.sentEmail) { await fail(); return; }
    try {
      const d = (await api("/auth/find/id", {
        method: "POST", body: { name: $("name").value.trim(), email: email, verifyToken: state.token }
      })).data;
      $("foundName").textContent = d.name + " 님의 아이디";
      $("foundId").textContent = d.userId;
      $("foundJoined").textContent = d.joinedAt ? "가입일 " + d.joinedAt : "";
      $("barTitle").textContent = "아이디 조회";
      $("formView").hidden = true; $("formFoot").hidden = true;
      $("resultView").hidden = false; $("resultFoot").hidden = false;
    } catch (e) {
      await fail();
    }
  }

  $("sendCode").addEventListener("click", sendCode);
  $("checkCode").addEventListener("click", checkCode);
  $("submitFind").addEventListener("click", submit);
  $("code").addEventListener("keydown", (ev) => { if (ev.key === "Enter") { ev.preventDefault(); checkCode(); } });
  // 코드를 받은 뒤 이름/이메일을 바꾸면 확인 상태를 무효로
  $("name").addEventListener("input", resetVerification);
  $("email").addEventListener("input", resetVerification);
  $("findIdForm").addEventListener("submit", (ev) => ev.preventDefault());
})();
