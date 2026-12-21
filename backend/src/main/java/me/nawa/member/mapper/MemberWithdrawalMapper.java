package me.nawa.member.mapper;

import java.util.List;
import me.nawa.member.domain.WithdrawalCheck;
import org.apache.ibatis.annotations.Param;

/**
 * 회원 탈퇴(#256)가 읽고 쓰는 SQL. 탈퇴는 여러 도메인의 행을 함께 정리하므로 그 문장을 한곳에
 * 모은다. 트랜잭션 구성과 잠금 순서는 {@code MemberWithdrawalTransactions}에 적었다.
 */
public interface MemberWithdrawalMapper {

    /** 없거나 지워진 회원이면 null이다. */
    String findMemberStatus(@Param("memberId") long memberId);

    /** 회원 행을 잠그고 상태를 돌려준다. 없거나 지워진 회원이면 null이다. */
    String lockMemberStatus(@Param("memberId") long memberId);

    /**
     * walletId가 null이면 지갑 항목은 열려 있지 않은 것으로 본다.
     *
     * @param anyPayableTopup {@code false}면 Stripe 결제가 진행 중인 충전만 막는다(조회 API). 카드 입력 전
     *                       충전은 탈퇴가 Stripe에서 취소하므로 회원에게 막는 항목으로 보이지 않는다.
     *                       {@code true}면 아직 결제할 수 있는 충전(QUOTED·FAILED)이 하나라도 남으면 막는다
     *                       (지갑을 닫는 판정).
     *                       취소한 뒤에도 남은 충전은 취소가 거절됐거나 그사이 새로 만든 것이다.
     */
    WithdrawalCheck findWithdrawalCheck(
            @Param("memberId") long memberId,
            @Param("walletId") Long walletId,
            @Param("anyPayableTopup") boolean anyPayableTopup);

    List<Long> lockActiveQrCodes(@Param("walletId") long walletId);

    int cancelActiveQrCodes(@Param("walletId") long walletId);

    int closeWallet(@Param("walletId") long walletId);

    int anonymizeAsWithdrawn(
            @Param("memberId") long memberId,
            @Param("displayName") String displayName);

    int deleteSocialAccounts(@Param("memberId") long memberId);

    int deletePushSubscriptions(@Param("memberId") long memberId);
}
