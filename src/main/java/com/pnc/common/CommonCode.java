package com.pnc.common;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** 공통 코드 (차종, 결제시점, 예약상태 등) */
@Entity
@Table(name = "common_code",
        uniqueConstraints = @UniqueConstraint(name = "uk_common_code", columnNames = {"comm_typ_cd", "code"}))
public class CommonCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "code_id")
    private Long id;

    @Column(name = "comm_typ_cd", length = 30, nullable = false)
    private String commTypCd;

    @Column(name = "code", length = 30, nullable = false)
    private String code;

    @Column(name = "code_name", length = 50, nullable = false)
    private String codeName;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "use_yn", length = 1, nullable = false)
    private String useYn = "Y";

    protected CommonCode() {
    }

    public CommonCode(String commTypCd, String code, String codeName, int sortOrder) {
        this.commTypCd = commTypCd;
        this.code = code;
        this.codeName = codeName;
        this.sortOrder = sortOrder;
    }

    public Long getId() { return id; }
    public String getCommTypCd() { return commTypCd; }
    public String getCode() { return code; }
    public String getCodeName() { return codeName; }
    public int getSortOrder() { return sortOrder; }
    public String getUseYn() { return useYn; }
}
