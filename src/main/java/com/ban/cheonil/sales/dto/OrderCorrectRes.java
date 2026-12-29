package com.ban.cheonil.sales.dto;

import com.ban.cheonil.payment.dto.PaymentCorrectionAction;

/** PUT /sales/orders/{seq} 응답 — 정정된 주문 seq + 결제 처리 결과 (프론트 안내 분기용). */
public record OrderCorrectRes(Long seq, PaymentCorrectionAction paymentAction) {}
