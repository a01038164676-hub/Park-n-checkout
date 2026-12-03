package com.pnc.payment;

import java.time.LocalDateTime;

import com.pnc.auth.AuthPrincipal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 결제수단 (ERD: PAYMENT.method_id 가 참조) - 토스페이먼츠 빌링키 */
@Entity
@Table(name = "payment_method")
public class PaymentMethod {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "method_id")
    private Long methodId;

    @Column(name = "user_id", length = 20)
    private String userId;

    @Column(name = "guest_id")
    private Long guestId;

    @Column(name = "customer_key", length = 64, nullable = false)
    private String customerKey;

    @Column(name = "billing_key", length = 200, nullable = false)
    private String billingKey;

    @Column(name = "card_company", length = 30)
    private String cardCompany;

    /** 마스킹된 카드번호 */
    @Column(name = "card_number", length = 30)
    private String cardNumber;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    protected PaymentMethod() {
    }

    public PaymentMethod(AuthPrincipal owner, String customerKey, String billingKey, String cardCompany, String cardNumber) {
        this.userId = owner.userId();
        this.guestId = owner.guestId();
        this.customerKey = customerKey;
        this.billingKey = billingKey;
        this.cardCompany = cardCompany;
        this.cardNumber = cardNumber;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isOwnedBy(AuthPrincipal p) {
        if (p == null) return false;
        if (p.isUser()) return p.userId().equals(userId);
        return guestId != null && guestId.equals(p.guestId());
    }

    public void deactivate() {
        this.active = false;
    }

    public Long getMethodId() { return methodId; }
    public String getUserId() { return userId; }
    public Long getGuestId() { return guestId; }
    public String getCustomerKey() { return customerKey; }
    public String getBillingKey() { return billingKey; }
    public String getCardCompany() { return cardCompany; }
    public String getCardNumber() { return cardNumber; }
    public boolean isActive() { return active; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
