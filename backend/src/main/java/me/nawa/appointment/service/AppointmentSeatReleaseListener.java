package me.nawa.appointment.service;

import lombok.RequiredArgsConstructor;
import me.nawa.appointment.event.AppointmentMemberLeftEvent;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 참여 취소가 커밋된 뒤 Redis 입장권 키를 지워 다음 요청이 DB로 다시 채우게 한다(#612).
 *
 * <p><b>커밋된 뒤에만 듣는다.</b> 취소가 커밋되기 전에 키를 지우면, 다음 요청이 취소 전 인원을 읽어
 * 다시 채워 빈자리가 매진으로 남는다. 롤백되면 이 메서드는 불리지 않는다.
 *
 * <p>지우기가 실패해도 취소는 이미 끝났으므로 {@link AppointmentSeatGate#invalidate}가 로그만 남긴다.
 * 이벤트가 트랜잭션 밖에서 발행되면 이 리스너는 불리지 않는다 — 발행 지점인
 * {@code leaveAppointment}는 {@code @Transactional}이다.
 */
@Component
@RequiredArgsConstructor
public class AppointmentSeatReleaseListener {

    private final AppointmentSeatGate seatGate;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMemberLeft(AppointmentMemberLeftEvent event) {
        seatGate.invalidate(event.appointmentId());
    }
}
