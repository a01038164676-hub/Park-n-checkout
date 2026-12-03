package com.pnc.payment;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentMethodRepository extends JpaRepository<PaymentMethod, Long> {

    List<PaymentMethod> findByUserIdAndActiveTrueOrderByMethodIdDesc(String userId);

    List<PaymentMethod> findByGuestIdAndActiveTrueOrderByMethodIdDesc(Long guestId);
}
