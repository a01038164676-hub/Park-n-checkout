/* 로그인 화면 */
(function () {
  "use strict";
  const { api, auth, message, safePath } = window.PNC;
  const $ = (id) => document.getElementById(id);
  const params = new URLSearchParams(location.search);
  const next = safePath(params.get("next"), "/main.html");

  if (auth.isLoggedIn()) { location.replace(next); return; }

  const form = $("loginForm");
  if (params.get("registered") === "1") PNC.toast("회원가입이 완료되었습니다. 로그인해 주세요.");

  /** 기획안: 틀리면 메시지 창 -> 확인 -> 입력창을 비운 처음 상태로 */
  async function fail() {
    await message("아이디 또는 비밀번호가 틀리거나 등록되지 않았습니다.");
    form.reset();
    $("userId").focus();
  }

  form.addEventListener("submit", async (ev) => {
    ev.preventDefault();
    const userId = $("userId").value.trim();
    const password = $("password").value;
    if (!userId || !password) { await fail(); return; }
    const btn = $("loginBtn");
    btn.disabled = true;
    try {
      const res = await api("/auth/login", { method: "POST", body: { userId: userId, password: password } });
      auth.save(res.data);
      location.href = next.indexOf("/login.html") === 0 ? "/main.html" : next;
    } catch (e) {
      if (e.status === 401 || e.status === 400 || e.code === "LOGIN_FAILED") await fail();
      else await message(e.message);
    } finally {
      btn.disabled = false;
    }
  });

  $("userId").focus();
})();
