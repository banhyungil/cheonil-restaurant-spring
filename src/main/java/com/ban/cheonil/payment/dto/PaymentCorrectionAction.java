package com.ban.cheonil.payment.dto;

/** 주문 정정 시 결제 처리 결과. */
public enum PaymentCorrectionAction {
  /** 결제 없음 / 금액 동일 — 결제 변경 없음. */
  NONE,
  /** 단일 결제 — 결제 금액 · 부가세를 새 주문금액으로 조정. */
  ADJUSTED,
  /** 분할 결제 — 결제 전체 취소 (PAID → COOKED). 재결제 필요. */
  CANCELED
}
