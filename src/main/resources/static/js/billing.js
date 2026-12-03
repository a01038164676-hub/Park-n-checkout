/* 토스페이먼츠 카드 등록 결과 (billing-success.html / billing-fail.html) */
(async function () {
  "use strict";
  const { api, auth, session, safePath, logout } = window.PNC;
  const $ = (id) => document.getElementById(id);
  const params = new URLSearchParams(location.search);
  const isSuccessPage = location.pathname.indexOf("billing-success") >= 0;
  // 회원가입 직후 카드 등록이면 끝나고 로그아웃 -> 로그인 화면 (기획안: 가입 완료 후 로그인 화면으로)
  const afterSignup = session("pnc.afterBilling") === "logout";
  const returnTo = safePath(session("pnc.returnTo"), afterSignup ? "/login.html" : "/main.html");
  $("back").href = returnTo;

  async function finishSignupFlow() {
    if (!afterSignup) return;
    session("pnc.afterBilling", null);
    await logout(null);
    $("back").textContent = "로그인화면";
    $("back").href = "/login.html?registered=1";
  }

  if (!isSuccessPage) {
    const code = params.get("code"), message = params.get("message");
    if (message) $("msg").textContent = message + (code ? " (" + code + ")" : "");
    if (afterSignup) $("msg").textContent += " 카드는 로그인 후 설정 > 결제수단 관리에서 다시 등록할 수 있습니다.";
    session("pnc.returnTo", null);
    await finishSignupFlow();
    return;
  }

  function done(ok, title, msg) {
    $("box").classList.toggle("fail", !ok);
    $("mark").textContent = ok ? "P" : "!";
    $("title").textContent = title;
    $("msg").textContent = msg;
    $("back").hidden = false;
  }

  const authKey = params.get("authKey"), customerKey = params.get("customerKey");
  if (!authKey || !customerKey) {
    done(false, "카드 등록 정보가 없습니다", "결제창에서 다시 등록해 주세요.");
  } else if (!auth.isLoggedIn()) {
    done(false, "로그인이 필요합니다", "로그인한 뒤 설정 > 결제수단 관리에서 카드를 다시 등록해 주세요.");
    $("back").href = "/login.html";
  } else {
    try {
      const c = (await api("/payment/card", { method: "POST", body: { authKey: authKey, customerKey: customerKey } })).data;
      done(true, "카드가 등록되었습니다", (c.cardCompany || "카드") + " " + (c.cardNumber || "")
        + (afterSignup ? " 카드로 예약 결제와 출차 정산을 할 수 있습니다. 이제 로그인해 주세요." : " 카드로 결제와 출차 정산을 할 수 있습니다."));
    } catch (e) {
      done(false, "카드를 등록하지 못했습니다", e.message + (afterSignup ? " 로그인 후 설정에서 다시 등록할 수 있습니다." : ""));
    }
  }
  session("pnc.returnTo", null);
  await finishSignupFlow();
})();
