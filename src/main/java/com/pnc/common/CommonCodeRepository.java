package com.pnc.common;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CommonCodeRepository extends JpaRepository<CommonCode, Long> {

    List<CommonCode> findByCommTypCdAndUseYnOrderBySortOrderAsc(String commTypCd, String useYn);

    boolean existsByCommTypCdAndCode(String commTypCd, String code);
}
