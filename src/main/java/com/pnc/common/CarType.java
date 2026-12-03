package com.pnc.common;

import java.util.List;

/**
 * 차종 코드 (COMMON_CODE 의 CAR_TYPE 과 동일)
 * 기획안 회원가입 화면의 차종: 경차 / 소형 / 중형 / 대형 / 기타 (+ 친환경 할인을 위한 전기·친환경차)
 * GENERAL / SUV / VAN 은 이전 버전에서 저장된 데이터를 읽기 위해 남겨 둔 값입니다.
 */
public enum CarType {
    COMPACT("경차"),
    SMALL("소형"),
    MIDSIZE("중형"),
    LARGE("대형"),
    EV("전기·친환경차"),
    ETC("기타"),

    // ---- 이전 버전 호환용 (새로 선택하는 화면에는 노출하지 않음)
    GENERAL("일반"),
    SUV("SUV"),
    VAN("승합");

    /** 회원가입·설정·예약 화면에서 선택할 수 있는 차종 (순서 그대로 표시) */
    public static final List<CarType> SELECTABLE = List.of(COMPACT, SMALL, MIDSIZE, LARGE, EV, ETC);

    private final String label;

    CarType(String label) {
        this.label = label;
    }

    public String getLabel() { return label; }

    /** 기계식·타워형 주차장 진입 제한 대상 (대형/SUV/승합) */
    public boolean isLarge() {
        return this == LARGE || this == SUV || this == VAN;
    }

    /** null/알 수 없는 값은 GENERAL(일반) 로 처리 */
    public static CarType from(String value) {
        if (value == null || value.isBlank()) return GENERAL;
        String v = value.trim().toUpperCase();
        for (CarType t : values()) {
            if (t.name().equals(v)) return t;
        }
        switch (value.trim()) {
            case "경차": return COMPACT;
            case "소형": case "소형차": return SMALL;
            case "중형": case "중형차": return MIDSIZE;
            case "대형": case "대형차": return LARGE;
            case "기타": return ETC;
            case "전기차": case "친환경차": case "전기": case "전기·친환경차": case "하이브리드": return EV;
            case "승합": case "승합차": return VAN;
            case "일반": return GENERAL;
            default: return GENERAL;
        }
    }
}
