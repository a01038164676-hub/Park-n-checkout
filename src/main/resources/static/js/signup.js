/* 회원가입 */
(function () {
  "use strict";
  const { api, auth, message, fieldMsg, carTypeOptions, registerCard, logout, session } = window.PNC;
  const $ = (id) => document.getElementById(id);
  const form = $("signupForm");

  const LABELS = {
    name: "이름", birthDate: "생년월일", phone: "전화번호", carType: "차종", email: "이메일 주소",
    userId: "아이디", password: "비밀번호", password2: "비밀번호 확인", payMethod: "결제수단"
  };

  function fillCarTypes() { $("carType").innerHTML = carTypeOptions("", "선택하세요"); }

  /** 비밀번호 확인: 다르면 "일치하지 않습니다.", 같으면 아무 문구도 없음 */
  function syncPwMatch() {
    const a = $("password").value, b = $("password2").value;
    fieldMsg($("pwMatch"), b && a !== b ? "일치하지 않습니다." : "", "err");
  }

  function syncPayHint() {
    const v = $("payMethod").value;
    $("payHint").textContent = v === "LATER"
      ? "가입 후 설정 > 결제수단 관리 또는 예약 화면에서 언제든 등록할 수 있습니다."
      : "카드를 고르면 가입 직후 토스페이먼츠 카드 등록 창으로 이동합니다.";
  }

  function resetAll() {
    form.reset();
    fillCarTypes();
    fieldMsg($("pwMatch"), "");
    syncPayHint();
    window.scrollTo(0, 0);
    $("name").focus();
  }

  function value(id) { return $(id).value.trim(); }

  async function create() {
    const missing = Object.keys(LABELS).filter((id) => !(id === "password" || id === "password2" ? $(id).value : value(id)));
    if (missing.length) {
      await message("다음 항목을 입력해 주세요.\n" + missing.map((id) => LABELS[id]).join(", "));
      $(missing[0]).focus();
      return;
    }
    if (!/^[0-9-]{9,15}$/.test(value("phone"))) { await message("전화번호는 숫자와 - 만 입력해 주세요. (예: 010-1234-5678)"); return; }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value("email"))) { await message("이메일 주소 형식이 올바르지 않습니다."); return; }
    if (!/^[A-Za-z0-9]{4,20}$/.test(value("userId"))) { await message("아이디는 영문·숫자 4~20자로 입력해 주세요."); return; }
    if (!/^(?=.*[A-Za-z])(?=.*\d)[\x21-\x7E]{8,20}$/.test($("password").value)) {
      await message("비밀번호는 영문과 숫자를 포함해 8~20자로 입력해 주세요."); return;
    }
    if ($("password").value !== $("password2").value) { syncPwMatch(); await message("비밀번호 확인이 일치하지 않습니다."); return; }

    const payMethod = $("payMethod").value;
    const body = {
      memberType: "USER",
      name: value("name"), birthDate: value("birthDate"), phone: value("phone"),
      carType: value("carType"), carNumber: value("carNumber") || null, email: value("email"),
      userId: value("userId"), password: $("password").value, passwordConfirm: $("password2").value
    };
    const btn = $("createBtn");
    btn.disabled = true;
    let res;
    try {
      res = await api("/auth/signup", { method: "POST", body: body });
    } catch (e) {
      btn.disabled = false;
      if (e.status === 409) {
        // 기획안: 중복 -> 메시지 창 -> 확인 -> 아무것도 입력되지 않은 회원가입 화면
        await message(e.message || "중복되는 내용이 있습니다. 다시 작성해주세요");
        resetAll();
      } else {
        await message(e.message);
      }
      return;
    }

    auth.save(res.data);   // 카드 등록에 필요한 임시 로그인 (등록 후 로그아웃하고 로그인 화면으로)
    await message("성공적으로 생성되었습니다. 감사합니다.");

    if (payMethod === "CARD") {
      session("pnc.afterBilling", "logout");
      try {
        await registerCard("/login.html?registered=1");
        return;   // 성공하면 토스 화면 -> billing-success 로 이동
      } catch (e) {
        session("pnc.afterBilling", null);
        if (e && e.code !== "USER_CANCEL") await message("카드 등록 창을 열지 못했습니다: " + (e.message || "알 수 없는 오류"));
        await message("카드는 로그인 후 설정 > 결제수단 관리에서 등록할 수 있습니다.");
      }
    }
    await logout("/login.html?registered=1");
  }

  fillCarTypes();
  syncPayHint();
  $("password").addEventListener("input", syncPwMatch);
  $("password2").addEventListener("input", syncPwMatch);
  $("payMethod").addEventListener("change", syncPayHint);
  $("createBtn").addEventListener("click", create);
  form.addEventListener("submit", (ev) => { ev.preventDefault(); create(); });
})();
