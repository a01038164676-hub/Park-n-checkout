package com.pnc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 기획안 플로우차트의 회원 기능: 회원가입(중복) -> 로그인 실패/성공 -> 아이디 찾기 -> 비밀번호 찾기/새 비밀번호 -> 설정(내 정보, 비밀번호 변경)
 * 메일 서버는 설정하지 않고 개발 모드(devCode)로 인증코드를 받습니다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pncaccount;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "pnc.public-data.sync-on-startup=false",
        "pnc.public-data.service-key=",
        "pnc.gemini.api-key=",
        "pnc.naver.client-id=",
        "pnc.naver.client-secret=",
        "pnc.mail.dev-mode=true"
})
@AutoConfigureMockMvc
class AccountFlowIntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper om;

    private JsonNode send(String method, String url, Object body, String token, ResultMatcher expect) throws Exception {
        var req = switch (method) {
            case "PUT" -> put(url);
            case "GET" -> get(url);
            default -> post(url);
        };
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(om.writeValueAsString(body));
        if (token != null) req.header("Authorization", "Bearer " + token);
        MvcResult r = mvc.perform(req).andExpect(expect).andReturn();
        return om.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private Map<String, Object> signupBody(String id, String email, String phone) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("memberType", "USER");
        m.put("userId", id);
        m.put("password", "first1234");
        m.put("passwordConfirm", "first1234");
        m.put("name", "홍길동");
        m.put("birthDate", "2001-02-03");
        m.put("phone", phone);
        m.put("email", email);
        m.put("carType", "MIDSIZE");
        return m;
    }

    @Test
    void signupLoginFindIdResetPasswordAndSettings() throws Exception {
        String id = "a" + UUID.randomUUID().toString().substring(0, 8);
        String email = id + "@pnc.test";
        String phone = "010" + String.format("%08d", Math.abs(id.hashCode()) % 100_000_000);

        // 회원가입 + 같은 아이디/이메일로 다시 가입 -> 409 중복
        JsonNode s = send("POST", "/auth/signup", signupBody(id, email, phone), null, status().isOk());
        String token = s.path("data").path("accessToken").asText();
        JsonNode dup = send("POST", "/auth/signup", signupBody(id, email, "01099998888"), null, status().isConflict());
        assertThat(dup.path("code").asText()).isEqualTo("DUPLICATE_DATA");
        assertThat(dup.path("message").asText()).startsWith("중복되는 내용이 있습니다");

        // 비밀번호 확인 불일치 -> 400
        Map<String, Object> mismatch = signupBody("b" + id, "b" + email, "01077776666");
        mismatch.put("passwordConfirm", "other1234");
        send("POST", "/auth/signup", mismatch, null, status().isBadRequest());

        // 새 차종(중형) 저장 확인
        JsonNode me = send("GET", "/user/me", null, token, status().isOk());
        assertThat(me.path("data").path("carType").asText()).isEqualTo("MIDSIZE");
        assertThat(me.path("data").path("birthDate").asText()).isEqualTo("2001-02-03");

        // 로그인 실패 문구
        JsonNode fail = send("POST", "/auth/login", Map.of("userId", id, "password", "wrong1234"), null, status().isUnauthorized());
        assertThat(fail.path("message").asText()).isEqualTo("아이디 또는 비밀번호가 틀리거나 등록되지 않았습니다.");

        // ---- 아이디 찾기
        JsonNode code = send("POST", "/auth/find/id/code", Map.of("name", "홍길동", "email", email), null, status().isOk());
        String devCode = code.path("data").path("devCode").asText();
        assertThat(devCode).hasSize(6);
        JsonNode wrong = send("POST", "/auth/find/id/verify", Map.of("email", email, "code", "000000".equals(devCode) ? "111111" : "000000"), null, status().isOk());
        assertThat(wrong.path("data").path("verified").asBoolean()).isFalse();
        assertThat(wrong.path("data").path("message").asText()).isEqualTo("일치하지 않습니다. 이메일을 확인하세요");
        JsonNode ok = send("POST", "/auth/find/id/verify", Map.of("email", email, "code", devCode), null, status().isOk());
        assertThat(ok.path("data").path("message").asText()).isEqualTo("확인되었습니다.");
        String idToken = ok.path("data").path("verifyToken").asText();
        // 이름이 다르면 일치하지 않음
        send("POST", "/auth/find/id", Map.of("name", "김철수", "email", email, "verifyToken", idToken), null, status().isNotFound());
        JsonNode found = send("POST", "/auth/find/id", Map.of("name", "홍길동", "email", email, "verifyToken", idToken), null, status().isOk());
        assertThat(found.path("data").path("userId").asText()).isEqualTo(id);
        // 토큰은 1회용
        send("POST", "/auth/find/id", Map.of("name", "홍길동", "email", email, "verifyToken", idToken), null, status().isBadRequest());

        // ---- 비밀번호 찾기
        send("POST", "/auth/find/pw/code", Map.of("name", "김철수", "userId", id), null, status().isNotFound());
        JsonNode pwCode = send("POST", "/auth/find/pw/code", Map.of("name", "홍길동", "userId", id), null, status().isOk());
        assertThat(pwCode.path("data").path("target").asText()).contains("***@pnc.test");
        JsonNode pwOk = send("POST", "/auth/find/pw/verify",
                Map.of("userId", id, "code", pwCode.path("data").path("devCode").asText()), null, status().isOk());
        String pwToken = pwOk.path("data").path("verifyToken").asText();

        JsonNode same = send("POST", "/auth/password/check", Map.of("verifyToken", pwToken, "newPassword", "first1234"), null, status().isOk());
        assertThat(same.path("data").path("usable").asBoolean()).isFalse();
        JsonNode weak = send("POST", "/auth/password/check", Map.of("verifyToken", pwToken, "newPassword", "short"), null, status().isOk());
        assertThat(weak.path("data").path("usable").asBoolean()).isFalse();
        JsonNode usable = send("POST", "/auth/password/check", Map.of("verifyToken", pwToken, "newPassword", "second1234"), null, status().isOk());
        assertThat(usable.path("data").path("message").asText()).isEqualTo("사용가능");

        JsonNode mm = send("POST", "/auth/password/reset",
                Map.of("verifyToken", pwToken, "newPassword", "second1234", "newPasswordConfirm", "second9999"), null, status().isBadRequest());
        assertThat(mm.path("code").asText()).isEqualTo("PASSWORD_MISMATCH");
        send("POST", "/auth/password/reset",
                Map.of("verifyToken", pwToken, "newPassword", "second1234", "newPasswordConfirm", "second1234"), null, status().isOk());

        // 비밀번호를 바꾸면 예전 로그인 세션은 끊기고, 새 비밀번호로만 로그인
        send("GET", "/user/me", null, token, status().isUnauthorized());
        send("POST", "/auth/login", Map.of("userId", id, "password", "first1234"), null, status().isUnauthorized());
        String token2 = send("POST", "/auth/login", Map.of("userId", id, "password", "second1234"), null, status().isOk())
                .path("data").path("accessToken").asText();

        // ---- 설정: 내 정보 수정 / 비밀번호 변경
        JsonNode prof = send("PUT", "/user/profile", Map.of("phone", "010-5555-4444", "email", "new." + email), token2, status().isOk());
        assertThat(prof.path("data").path("email").asText()).isEqualTo("new." + email);
        send("PUT", "/user/password",
                Map.of("currentPassword", "wrong0000", "newPassword", "third1234", "newPasswordConfirm", "third1234"), token2, status().isBadRequest());
        send("PUT", "/user/password",
                Map.of("currentPassword", "second1234", "newPassword", "third1234", "newPasswordConfirm", "third1234"), token2, status().isOk());
        send("POST", "/auth/login", Map.of("userId", id, "password", "third1234"), null, status().isOk());
    }

    @Test
    void findIdWithUnknownEmailLooksTheSameButNeverMatches() throws Exception {
        JsonNode code = send("POST", "/auth/find/id/code", Map.of("name", "없는사람", "email", "nobody@pnc.test"), null, status().isOk());
        assertThat(code.path("data").path("mailSent").asBoolean()).isFalse();
        JsonNode ok = send("POST", "/auth/find/id/verify",
                Map.of("email", "nobody@pnc.test", "code", code.path("data").path("devCode").asText()), null, status().isOk());
        send("POST", "/auth/find/id",
                Map.of("name", "없는사람", "email", "nobody@pnc.test", "verifyToken", ok.path("data").path("verifyToken").asText()),
                null, status().isNotFound());
    }
}
