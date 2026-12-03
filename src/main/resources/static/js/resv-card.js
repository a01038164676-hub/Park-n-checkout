/* 예약 정보 카드 (나의 예약 / 과거예약조회 공용) */
(function () {
  "use strict";
  const { won, esc, pad, dateLabel, dateTimeLabel, statusLabel } = window.PNC;

  function payText(r) {
    if (r.payTiming === "PREPAY") return "선불 결제";
    return r.payMethod === "ONSITE" ? "후불, 현장결제" : "후불, 등록 카드 자동 정산";
  }

  /**
   * @param r     예약 응답
   * @param opts  { actions: 취소/출차 버튼 표시, selectable: 선택 모드, selected: 선택됨 }
   */
  function reservationCard(r, opts) {
    const o = opts || {};
    const time = pad(r.startHour) + ":00 ~ " + pad(r.startHour + r.usageHours) + ":00";
    let money = '<div class="money"><span>' + (r.status === "CHECKED_OUT" || r.payTiming === "PREPAY" ? "결제 금액" : "예정 금액")
      + '</span><b class="num">' + won(r.totalFee) + "</b></div>";
    if (r.overtimeFee > 0) {
      money += '<div class="money"><span>초과 요금 (' + r.overtimeMinutes + '분)</span><b class="num">' + won(r.overtimeFee) + "</b></div>";
    }
    if (r.checkoutAt) money += '<div class="money"><span>출차</span><span>' + esc(dateTimeLabel(r.checkoutAt)) + "</span></div>";
    let acts = "";
    if (o.actions) {
      if (r.status === "CONFIRMED") acts += '<button type="button" class="btn btn-sign btn-sm" data-checkout="' + r.reservationId + '">출차 정산</button>';
      if (r.cancellable) acts += '<button type="button" class="btn btn-danger btn-sm" data-cancel="' + r.reservationId + '">예약 취소</button>';
    }
    const sel = o.selectable
      ? ' role="checkbox" tabindex="0" aria-checked="' + (o.selected ? "true" : "false") + '" data-select="' + r.reservationId + '"'
      : "";
    return '<article class="resv' + (o.selectable ? " selectable" : "") + '"' + sel + ">"
      + (o.selectable ? '<span class="check" aria-hidden="true"></span>' : "")
      + '<div class="resv-top"><h3>' + esc(r.lotName) + '</h3><span class="status ' + esc(r.status) + '">' + esc(statusLabel(r.status)) + "</span></div>"
      + '<p class="meta">' + esc(dateLabel(r.visitDate)) + ", " + time + " (" + r.usageHours + "시간)</p>"
      + '<p class="meta2">' + esc(r.carNumber || "") + (r.carNumber ? ", " : "") + esc(payText(r)) + "</p>"
      + money
      + (acts ? '<div class="acts">' + acts + "</div>" : "")
      + "</article>";
  }

  window.PNC.reservationCard = reservationCard;
})();
