package com.pnc.auth;

import java.util.regex.Pattern;

/** 비밀번호 규칙: 영문 + 숫자 포함 8~20자 (공백 제외, 특수문자 사용 가능) */
public final class PasswordPolicy {

    private static final Pattern RULE = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d)[\\x21-\\x7E]{8,20}$");

    private PasswordPolicy() {
    }

    public static boolean isValid(String password) {
        return password != null && RULE.matcher(password).matches();
    }
}
