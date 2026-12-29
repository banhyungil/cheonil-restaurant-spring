package com.ban.cheonil.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.ban.cheonil.menu.MenuCategoryRepo;
import com.ban.cheonil.menu.MenuRepo;
import com.ban.cheonil.menu.entity.Menu;
import com.ban.cheonil.menu.entity.MenuCategory;
import com.ban.cheonil.order.OrderRepo;
import com.ban.cheonil.order.OrderService;
import com.ban.cheonil.order.dto.OrderCreateReq;
import com.ban.cheonil.order.dto.OrderMenuReq;
import com.ban.cheonil.order.entity.OrderStatus;
import com.ban.cheonil.payment.PaymentRepo;
import com.ban.cheonil.payment.PaymentService;
import com.ban.cheonil.payment.dto.PaymentCorrectionAction;
import com.ban.cheonil.payment.dto.PaymentCreateReq;
import com.ban.cheonil.payment.dto.PaymentSplitItem;
import com.ban.cheonil.payment.dto.PaymentSplitReq;
import com.ban.cheonil.payment.entity.PayType;
import com.ban.cheonil.payment.entity.Payment;
import com.ban.cheonil.store.StoreRepo;
import com.ban.cheonil.store.entity.Store;

/** {@link SalesService#correctOrder} — 상태 무관 주문 정정 + 결제 조정 정책 (없음 / 단일 조정 / 분할 취소). */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Import({SalesService.class, OrderService.class, PaymentService.class})
class SalesServiceCorrectOrderTest {

  @Container
  static PostgreSQLContainer pg = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

  @DynamicPropertySource
  static void props(DynamicPropertyRegistry r) {
    r.add("spring.datasource.url", pg::getJdbcUrl);
    r.add("spring.datasource.username", pg::getUsername);
    r.add("spring.datasource.password", pg::getPassword);
    r.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
  }

  static final OffsetDateTime PAY_AT = OffsetDateTime.parse("2026-12-20T12:30:00+09:00");

  @Autowired SalesService salesService;
  @Autowired OrderService orderService;
  @Autowired PaymentService paymentService;
  @Autowired OrderRepo orderRepo;
  @Autowired PaymentRepo paymentRepo;
  @Autowired StoreRepo storeRepo;
  @Autowired MenuRepo menuRepo;
  @Autowired MenuCategoryRepo menuCtgRepo;

  Short storeSeq;
  Short otherStoreSeq;
  Short menuSeq;

  @BeforeEach
  void setUp() {
    storeSeq = saveStore("A식당");
    otherStoreSeq = saveStore("B식당");
    menuSeq = saveMenu("제육", 10_000);
  }

  @Test
  @DisplayName("결제 없음 (READY) — 주문만 수정, 결제 변경 없음")
  void noPayment() {
    Long seq = createOrder(1);

    var res = salesService.correctOrder(seq, req(storeSeq, 2, "덜맵게"));

    assertThat(res.paymentAction()).isEqualTo(PaymentCorrectionAction.NONE);
    var order = orderRepo.findById(seq).orElseThrow();
    assertThat(order.getAmount()).isEqualTo(20_000);
    assertThat(order.getCmt()).isEqualTo("덜맵게");
    assertThat(paymentRepo.findByOrderSeq(seq)).isEmpty();
  }

  @Test
  @DisplayName("단일 카드 결제 — 결제 금액 = 새 주문금액, vat 재계산, payType · payAt 유지, PAID 유지")
  void singleCardAdjusted() {
    Long seq = createOrder(1);
    paymentService.create(new PaymentCreateReq(seq, PayType.CARD, PAY_AT));

    var res = salesService.correctOrder(seq, req(storeSeq, 3, null));

    assertThat(res.paymentAction()).isEqualTo(PaymentCorrectionAction.ADJUSTED);
    List<Payment> payments = paymentRepo.findByOrderSeq(seq);
    assertThat(payments).hasSize(1);
    Payment p = payments.getFirst();
    assertThat(p.getAmount()).isEqualTo(30_000);
    assertThat(p.getVat()).isEqualTo(3_000);
    assertThat(p.getPayType()).isEqualTo(PayType.CARD);
    assertThat(p.getPayAt().toInstant()).isEqualTo(PAY_AT.toInstant());
    assertThat(orderRepo.findById(seq).orElseThrow().getStatus()).isEqualTo(OrderStatus.PAID);
  }

  @Test
  @DisplayName("단일 현금 결제 — 금액만 조정, vat 0 유지")
  void singleCashAdjusted() {
    Long seq = createOrder(2);
    paymentService.create(new PaymentCreateReq(seq, PayType.CASH, PAY_AT));

    salesService.correctOrder(seq, req(storeSeq, 1, null));

    Payment p = paymentRepo.findByOrderSeq(seq).getFirst();
    assertThat(p.getAmount()).isEqualTo(10_000);
    assertThat(p.getVat()).isZero();
  }

  @Test
  @DisplayName("분할 결제 + 금액 변경 — 결제 전체 취소, PAID → COOKED")
  void splitCanceled() {
    Long seq = createOrder(2);
    paymentService.createSplit(
        new PaymentSplitReq(
            seq,
            List.of(
                new PaymentSplitItem(PayType.CASH, 5_000),
                new PaymentSplitItem(PayType.CARD, 15_000)),
            PAY_AT));

    var res = salesService.correctOrder(seq, req(storeSeq, 3, null));

    assertThat(res.paymentAction()).isEqualTo(PaymentCorrectionAction.CANCELED);
    assertThat(paymentRepo.findByOrderSeq(seq)).isEmpty();
    var order = orderRepo.findById(seq).orElseThrow();
    assertThat(order.getStatus()).isEqualTo(OrderStatus.COOKED);
    assertThat(order.getAmount()).isEqualTo(30_000);
  }

  @Test
  @DisplayName("분할 결제 + 금액 동일 (매장 · 비고만 변경) — 결제 유지")
  void splitSameAmountKept() {
    Long seq = createOrder(2);
    paymentService.createSplit(
        new PaymentSplitReq(
            seq,
            List.of(
                new PaymentSplitItem(PayType.CASH, 5_000),
                new PaymentSplitItem(PayType.CARD, 15_000)),
            PAY_AT));

    var res = salesService.correctOrder(seq, req(otherStoreSeq, 2, "포장"));

    assertThat(res.paymentAction()).isEqualTo(PaymentCorrectionAction.NONE);
    assertThat(paymentRepo.findByOrderSeq(seq)).hasSize(2);
    var order = orderRepo.findById(seq).orElseThrow();
    assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    assertThat(order.getStoreSeq()).isEqualTo(otherStoreSeq);
  }

  /* ---- helpers ---- */

  private Long createOrder(int cnt) {
    return orderService.create(req(storeSeq, cnt, null)).seq();
  }

  private OrderCreateReq req(Short store, int cnt, String cmt) {
    return new OrderCreateReq(store, List.of(new OrderMenuReq(menuSeq, 10_000, (short) cnt)), cmt);
  }

  private Short saveStore(String nm) {
    var s = new Store();
    s.setCtgSeq((short) 1);
    s.setNm(nm);
    s.setActive(true);
    s.setIsSale(true);
    s.setIsPurchase(false);
    return storeRepo.saveAndFlush(s).getSeq();
  }

  private Short saveMenu(String nm, int price) {
    var ctg = new MenuCategory();
    ctg.setNm("식사");
    Short ctgSeq = menuCtgRepo.saveAndFlush(ctg).getSeq();

    var m = new Menu();
    m.setCtgSeq(ctgSeq);
    m.setNm(nm);
    m.setPrice(price);
    m.setActive(true);
    return menuRepo.saveAndFlush(m).getSeq();
  }
}
