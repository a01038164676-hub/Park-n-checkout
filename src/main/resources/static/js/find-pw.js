/* 비밀번호 찾기: 이름 + 아이디 확인 -> 가입 이메일 코드 확인 -> 새 비밀번호 생성 */
(function () {
  "use strict";
  const { api, message, confirmBox, fieldMsg } = window.PNC;
  const $ = (id) => document.getElementById(id);
  const state = { view: "identify", name: null, userId: null, token: null, checkedPw: null };
  const VIEWS = ["identify", "verify", "new"];

  function show(view) {
    state.view = view;
    VIEWS.forEach((v) => {
      $(v + "View").hidden = v !== view;
      $(v + "Foot").hidden = v !== view;
    });
    $("barTitle").textContent = view === "new" ? "새 비밀번호 생성" : "비밀번호 찾기";
    window.scrollTo(0, 0);
  }

  function resetIdentify() {
    $("identifyForm").reset();
    state.name = null; state.userId = null; state.token = null; state.checkedPw = null;
    $("name").focus();
  }

  function resetNew() {
    $("newForm").reset();
    state.checkedPw = null;
    fieldMsg($("pwMsg"), "");
    $("newPw").focus();
  }

  function renderSent(d) {
    let lead = "가입할 때 등록한 이메일 " + d.target + " (으)로 코드를 보냈습니다. " + d.validMinutes + "분 안에 입력하세요.";
    if (!d.mailSent) lead += " (메일 서버가 설정되지 않아 실제 메일은 발송되지 않았습니다)";
    $("verifyLead").textContent = lead;
    $("devCode").hidden = !d.devCode;
    $("devCode").textContent = d.devCode ? "개발 모드 코드: " + d.devCode : "";
  }

  async function requestCode(name, userId) {
    return (await api("/auth/find/pw/code", { method: "POST", body: { name: name, userId: userId } })).data;
  }

  // 1단계: 이름 + 아이디를 DB 와 대조
  async function identify() {
    const name = $("name").value.trim();
    const userId = $("userId").value.trim();
    if (!name || !userId) { await message("이름과 아이디를 입력하세요."); return; }
    const btn = $("identifyBtn");
    btn.disabled = true;
    try {
      const d = await requestCode(name, userId);
      state.name = name; state.userId = userId; state.token = null;
      $("code").value = "";
      fieldMsg($("codeMsg"), "");
      renderSent(d);
      show("verify");
      $("code").focus();
    } catch (e) {
      if (e.code === "ACCOUNT_NOT_MATCHED") {
        await message("정보가 일치하지 않습니다. 다시 작성해주세요");
        resetIdentify();
      } else {
        await message(e.message);
      }
    } finally {
      btn.disabled = false;
    }
  }

  // 2단계: 코드 확인
  async function checkCode() {
    const code = $("code").value.trim();
    if (!code) { fieldMsg($("codeMsg"), "코드를 입력하세요.", "err"); return; }
    try {
      const d = (await api("/auth/find/pw/verify", { method: "POST", body: { userId: state.userId, code: code } })).data;
      state.token = d.verified ? d.verifyToken : null;
      fieldMsg($("codeMsg"), d.verified ? "확인되었습니다." : "일치하지 않습니다. 이메일을 확인하세요", d.verified ? "ok" : "err");
    } catch (e) {
      fieldMsg($("codeMsg"), e.message, "err");
    }
  }

  async function verifyNext() {
    if (!state.token) { await message("코드 확인을 먼저 해주세요."); return; }
    resetNew();
    show("new");
    $("newPw").focus();
  }

  async function resend() {
    try {
      const d = await requestCode(state.name, state.userId);
      state.token = null;
      $("code").value = "";
      fieldMsg($("codeMsg"), "");
      renderSent(d);
      PNC.toast("코드를 다시 보냈습니다.");
    } catch (e) {
      await message(e.message);
    }
  }

  // 3단계: 중복확인 (규칙 + 지금 비밀번호와 같은지)
  async function checkPw() {
    const pw = $("newPw").value;
    if (!pw) { fieldMsg($("pwMsg"), "새 비밀번호를 입력하세요.", "err"); return; }
    try {
      const d = (await api("/auth/password/check", { method: "POST", body: { verifyToken: state.token, newPassword: pw } })).data;
      state.checkedPw = d.usable ? pw : null;
      fieldMsg($("pwMsg"), d.message, d.usable ? "ok" : "err");
    } catch (e) {
      state.checkedPw = null;
      if (e.code === "VERIFY_REQUIRED") { await expired(e.message); return; }
      fieldMsg($("pwMsg"), e.message, "err");
    }
  }

  async function expired(text) {
    await message(text);
    resetIdentify();
    show("identify");
  }

  async function createPw() {
    const pw = $("newPw").value;
    const pw2 = $("newPw2").value;
    if (!pw || pw !== pw2) {
      await message("일치하지 않습니다. 다시 작성해주세요");
      resetNew();
      return;
    }
    if (state.checkedPw !== pw) { await message("새 비밀번호의 중복확인을 먼저 해주세요."); return; }
    const btn = $("createPw");
    btn.disabled = true;
    try {
      await api("/auth/password/reset", {
        method: "POST", body: { verifyToken: state.token, newPassword: pw, newPasswordConfirm: pw2 }
      });
      await message("성공적으로 비밀번호가 생성되었습니다.");
      location.href = "/login.html";
    } catch (e) {
      if (e.code === "VERIFY_REQUIRED") await expired(e.message);
      else if (e.code === "PASSWORD_MISMATCH") { await message("일치하지 않습니다. 다시 작성해주세요"); resetNew(); }
      else await message(e.message);
    } finally {
      btn.disabled = false;
    }
  }

  async function back() {
    if (state.view === "identify") { location.href = "/find.html"; return; }
    if (state.view === "verify") { show("identify"); return; }
    if (await confirmBox("비밀번호 만들기를 그만두고 처음 단계로 돌아갈까요?", "돌아가기", "계속 작성")) {
      resetIdentify();
      show("identify");
    }
  }

  $("backBtn").addEventListener("click", back);
  $("identifyBtn").addEventListener("click", identify);
  $("identifyForm").addEventListener("submit", (ev) => { ev.preventDefault(); identify(); });
  $("checkCode").addEventListener("click", checkCode);
  $("code").addEventListener("keydown", (ev) => { if (ev.key === "Enter") { ev.preventDefault(); checkCode(); } });
  $("verifyNext").addEventListener("click", verifyNext);
  $("resend").addEventListener("click", resend);
  $("checkPw").addEventListener("click", checkPw);
  $("newPw").addEventListener("input", () => { state.checkedPw = null; fieldMsg($("pwMsg"), ""); });
  $("createPw").addEventListener("click", createPw);
  $("newForm").addEventListener("submit", (ev) => ev.preventDefault());
  show("identify");
})();
