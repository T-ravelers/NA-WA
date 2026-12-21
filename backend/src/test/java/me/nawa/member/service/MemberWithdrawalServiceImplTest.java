package me.nawa.member.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 탈퇴가 트랜잭션 두 개로 나뉘어 있는지 지킨다. 바깥 withdraw에 {@code @Transactional}이 붙으면 두
 * 단계가 한 트랜잭션으로 합쳐져 교착이 되살아나는데, 빌드도 다른 테스트도 실패하지 않는다.
 * 교착 테스트는 스프링 프록시 대신 단계별 트랜잭션을 직접 열기 때문에 이 회귀를 보지 못한다.
 */
class MemberWithdrawalServiceImplTest {

    @Test
    void withdraw_doesNotWrapBothStepsInOneTransaction() throws Exception {
        assertNull(MemberWithdrawalServiceImpl.class.getAnnotation(Transactional.class));
        assertNull(MemberWithdrawalServiceImpl.class
                .getMethod("withdraw", long.class)
                .getAnnotation(Transactional.class));
    }

    @Test
    void eachStepRunsInItsOwnTransaction() throws Exception {
        Transactional closeWallet = MemberWithdrawalTransactions.class
                .getMethod("closeWallet", long.class)
                .getAnnotation(Transactional.class);
        assertNotNull(closeWallet);
        assertEquals(Isolation.READ_COMMITTED, closeWallet.isolation());
        assertNotNull(MemberWithdrawalTransactions.class
                .getMethod("eraseIdentity", long.class)
                .getAnnotation(Transactional.class));
    }
}
